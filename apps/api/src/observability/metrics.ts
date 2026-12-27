import { Counter, Histogram, Registry } from 'prom-client';

export interface RouteMetricSnapshot {
  method: string;
  route: string;
  totalRequests: number;
  countsByStatus: Record<string, number>;
  latencyMs: {
    count: number;
    avg: number;
    p50: number;
    p95: number;
    p99: number;
    max: number;
  };
}

export interface MetricsSummaryJson {
  env: string;
  uptimeSeconds: number;
  totals: {
    requests: number;
    byStatusClass: Record<string, number>;
    byStatusCode: Record<string, number>;
  };
  endpoints: RouteMetricSnapshot[];
}

const MAX_LATENCY_SAMPLES = 500;

function percentile(sorted: number[], p: number): number {
  if (sorted.length === 0) return 0;
  const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil((p / 100) * sorted.length) - 1));
  return Number(sorted[idx].toFixed(2));
}

export class MetricsService {
  readonly registry: Registry;
  private readonly env: string;
  private readonly startedAt = Date.now();
  private readonly httpRequestsTotal: Counter<'env' | 'method' | 'route' | 'status_code' | 'status_class'>;
  private readonly httpRequestDurationMs: Histogram<'env' | 'method' | 'route' | 'status_code'>;
  private readonly counterEventsTotal: Counter<'env' | 'event_type'>;

  // In-memory rolling stats for instant JSON inspection at GET /api/v1/admin/metrics
  private totalRequests = 0;
  private readonly byStatusCode = new Map<string, number>();
  private readonly byStatusClass = new Map<string, number>();
  private readonly routeStats = new Map<
    string,
    {
      method: string;
      route: string;
      total: number;
      countsByStatus: Map<string, number>;
      latencies: number[];
      latencySum: number;
      latencyMax: number;
    }
  >();

  constructor(env: string) {
    this.env = env;
    this.registry = new Registry();

    this.httpRequestsTotal = new Counter({
      name: 'counter_app_http_requests_total',
      help: 'Total HTTP requests partitioned by method, normalized route, and status code',
      labelNames: ['env', 'method', 'route', 'status_code', 'status_class'],
      registers: [this.registry]
    });

    this.httpRequestDurationMs = new Histogram({
      name: 'counter_app_http_request_duration_ms',
      help: 'HTTP request latency distribution in milliseconds',
      labelNames: ['env', 'method', 'route', 'status_code'],
      buckets: [5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000],
      registers: [this.registry]
    });

    this.counterEventsTotal = new Counter({
      name: 'counter_app_events_total',
      help: 'Total counter domain events (increment, undo, migration, import)',
      labelNames: ['env', 'event_type'],
      registers: [this.registry]
    });
  }

  recordHttpRequest(params: {
    method: string;
    route: string;
    statusCode: number;
    durationMs: number;
  }): void {
    const method = params.method.toUpperCase();
    const route = params.route || 'UNMATCHED';
    const statusCode = String(params.statusCode);
    const statusClass = `${Math.floor(params.statusCode / 100)}xx`;
    const duration = Math.max(0, Number(params.durationMs.toFixed(2)));

    this.httpRequestsTotal.inc({
      env: this.env,
      method,
      route,
      status_code: statusCode,
      status_class: statusClass
    });

    this.httpRequestDurationMs.observe(
      {
        env: this.env,
        method,
        route,
        status_code: statusCode
      },
      duration
    );

    this.totalRequests += 1;
    this.byStatusCode.set(statusCode, (this.byStatusCode.get(statusCode) ?? 0) + 1);
    this.byStatusClass.set(statusClass, (this.byStatusClass.get(statusClass) ?? 0) + 1);

    const key = `${method} ${route}`;
    let entry = this.routeStats.get(key);
    if (!entry) {
      entry = {
        method,
        route,
        total: 0,
        countsByStatus: new Map(),
        latencies: [],
        latencySum: 0,
        latencyMax: 0
      };
      this.routeStats.set(key, entry);
    }

    entry.total += 1;
    entry.countsByStatus.set(statusCode, (entry.countsByStatus.get(statusCode) ?? 0) + 1);
    entry.latencySum += duration;
    if (duration > entry.latencyMax) entry.latencyMax = duration;
    entry.latencies.push(duration);
    if (entry.latencies.length > MAX_LATENCY_SAMPLES) {
      entry.latencies.shift();
    }
  }

  recordCounterEvent(eventType: string): void {
    this.counterEventsTotal.inc({
      env: this.env,
      event_type: eventType
    });
  }

  async getPrometheusMetrics(): Promise<string> {
    return this.registry.metrics();
  }

  getJsonSummary(): MetricsSummaryJson {
    const endpoints: RouteMetricSnapshot[] = [];
    for (const entry of this.routeStats.values()) {
      const sorted = [...entry.latencies].sort((a, b) => a - b);
      endpoints.push({
        method: entry.method,
        route: entry.route,
        totalRequests: entry.total,
        countsByStatus: Object.fromEntries(entry.countsByStatus.entries()),
        latencyMs: {
          count: entry.total,
          avg: entry.total > 0 ? Number((entry.latencySum / entry.total).toFixed(2)) : 0,
          p50: percentile(sorted, 50),
          p95: percentile(sorted, 95),
          p99: percentile(sorted, 99),
          max: Number(entry.latencyMax.toFixed(2))
        }
      });
    }

    endpoints.sort((a, b) => b.totalRequests - a.totalRequests);

    return {
      env: this.env,
      uptimeSeconds: Math.floor((Date.now() - this.startedAt) / 1000),
      totals: {
        requests: this.totalRequests,
        byStatusClass: Object.fromEntries(this.byStatusClass.entries()),
        byStatusCode: Object.fromEntries(this.byStatusCode.entries())
      },
      endpoints
    };
  }
}
