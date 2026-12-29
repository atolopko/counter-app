import { initializeApp } from 'firebase/app';
import { getAuth, GoogleAuthProvider } from 'firebase/auth';

export const FIREBASE_CONFIG = {
  apiKey: import.meta.env.VITE_FIREBASE_API_KEY || 'AIzaSyAdT7eBP2xzjo21A-dTwwLKSCvQbg0xrEk',
  authDomain: import.meta.env.VITE_FIREBASE_AUTH_DOMAIN || 'counter-app-202612.firebaseapp.com',
  projectId: import.meta.env.VITE_FIREBASE_PROJECT_ID || 'counter-app-202612',
  storageBucket:
    import.meta.env.VITE_FIREBASE_STORAGE_BUCKET || 'counter-app-202612.firebasestorage.app',
  messagingSenderId: import.meta.env.VITE_FIREBASE_MESSAGING_SENDER_ID || '327148059325',
  appId: import.meta.env.VITE_FIREBASE_APP_ID || '' // Populated in Issue W7 after `firebase apps:create WEB`
};

export const firebaseApp = initializeApp(FIREBASE_CONFIG);
export const firebaseAuth = getAuth(firebaseApp);
export const googleProvider = new GoogleAuthProvider();
googleProvider.setCustomParameters({ prompt: 'select_account' });
