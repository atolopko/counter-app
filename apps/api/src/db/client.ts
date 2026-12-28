import fs from 'node:fs';
import path from 'node:path';
import pg from 'pg';
import { PGlite } from '@electric-sql/pglite';

// Ensure PostgreSQL DATE (OID 1082) returns clean YYYY-MM-DD strings consistently across pg & PGlite
pg.types.setTypeParser(1082, (val: string) => val);

export interface QueryResult<T extends Record<string, unknown> = Record<string, unknown>> {
  rows: T[];
  rowCount: number;
}

export interface QueryExecutor {
  query<T extends Record<string, unknown> = Record<string, unknown>>(
    sql: string,
    params?: unknown[]
  ): Promise<QueryResult<T>>;
}

export interface DbClient extends QueryExecutor {
  readonly driver: 'pg' | 'pglite';
  exec(sql: string): Promise<void>;
  transaction<T>(fn: (tx: QueryExecutor) => Promise<T>): Promise<T>;
  ping(): Promise<boolean>;
  close(): Promise<void>;
}

class PgPoolClient implements DbClient {
  readonly driver = 'pg' as const;
  private pool: pg.Pool;

  constructor(connectionString: string) {
    const isLocal =
      connectionString.includes('localhost') || connectionString.includes('127.0.0.1');
    this.pool = new pg.Pool({
      connectionString,
      max: 10,
      idleTimeoutMillis: 30000,
      connectionTimeoutMillis: 10000,
      ssl: isLocal ? undefined : { rejectUnauthorized: false }
    });
  }

  async query<T extends Record<string, unknown> = Record<string, unknown>>(
    sql: string,
    params: unknown[] = []
  ): Promise<QueryResult<T>> {
    const res = await this.pool.query<T>(sql, params);
    return { rows: res.rows, rowCount: res.rowCount ?? res.rows.length };
  }

  async exec(sql: string): Promise<void> {
    await this.pool.query(sql);
  }

  async transaction<T>(fn: (tx: QueryExecutor) => Promise<T>): Promise<T> {
    const client = await this.pool.connect();
    try {
      await client.query('BEGIN');
      const tx: QueryExecutor = {
        async query<R extends Record<string, unknown> = Record<string, unknown>>(
          sql: string,
          params: unknown[] = []
        ) {
          const res = await client.query<R>(sql, params);
          return { rows: res.rows, rowCount: res.rowCount ?? res.rows.length };
        }
      };
      const result = await fn(tx);
      await client.query('COMMIT');
      return result;
    } catch (err) {
      await client.query('ROLLBACK');
      throw err;
    } finally {
      client.release();
    }
  }

  async ping(): Promise<boolean> {
    const res = await this.query<{ ok: number }>('SELECT 1 AS ok');
    return res.rows[0]?.ok === 1;
  }

  async close(): Promise<void> {
    await this.pool.end();
  }
}

class PGliteDbClient implements DbClient {
  readonly driver = 'pglite' as const;
  private db: PGlite;

  constructor(dataDir?: string) {
    if (dataDir && dataDir !== ':memory:') {
      const resolved = path.resolve(dataDir);
      fs.mkdirSync(resolved, { recursive: true });
      this.db = new PGlite(resolved);
    } else {
      this.db = new PGlite();
    }
  }

  private normalizeRow<T extends Record<string, unknown>>(row: T): T {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(row)) {
      if (v instanceof Date && !Number.isNaN(v.getTime())) {
        out[k] = v.toISOString();
      } else {
        out[k] = v;
      }
    }
    return out as T;
  }

  async query<T extends Record<string, unknown> = Record<string, unknown>>(
    sql: string,
    params: unknown[] = []
  ): Promise<QueryResult<T>> {
    const res = await this.db.query<T>(sql, params);
    return {
      rows: res.rows.map((r) => this.normalizeRow(r)),
      rowCount: res.affectedRows ?? res.rows.length
    };
  }

  async exec(sql: string): Promise<void> {
    await this.db.exec(sql);
  }

  async transaction<T>(fn: (tx: QueryExecutor) => Promise<T>): Promise<T> {
    return this.db.transaction(async (pgTx) => {
      const tx: QueryExecutor = {
        query: async <R extends Record<string, unknown> = Record<string, unknown>>(
          sql: string,
          params: unknown[] = []
        ) => {
          const res = await pgTx.query<R>(sql, params);
          return {
            rows: res.rows.map((r) => this.normalizeRow(r)),
            rowCount: res.affectedRows ?? res.rows.length
          };
        }
      };
      return fn(tx);
    });
  }

  async ping(): Promise<boolean> {
    const res = await this.query<{ ok: number }>('SELECT 1 AS ok');
    return Number(res.rows[0]?.ok) === 1;
  }

  async close(): Promise<void> {
    await this.db.close();
  }
}

export function createDbClient(options: { databaseUrl?: string; pgliteDataDir?: string }): DbClient {
  if (options.databaseUrl && options.databaseUrl.trim().length > 0) {
    return new PgPoolClient(options.databaseUrl.trim());
  }
  return new PGliteDbClient(options.pgliteDataDir);
}
