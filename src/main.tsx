import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
import { ErrorBoundary } from './ui/components/ErrorBoundary';
import { isTauriRuntime } from './services/platform-bridge';
import { initializeTauriHostAdapter } from './services/tauri-host-init';
import 'pdfjs-dist/web/pdf_viewer.css';
import './index.css';

initializeTauriHostAdapter();

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <ErrorBoundary>
      <App />
    </ErrorBoundary>
  </React.StrictMode>
);

// Register PWA service worker on Web only (desktop Tauri serves bundled local assets directly)
if ('serviceWorker' in navigator && import.meta.env.PROD && !isTauriRuntime()) {
  window.addEventListener('load', () => {
    const hadController = Boolean(navigator.serviceWorker.controller);
    let hasReloaded = false;

    navigator.serviceWorker.addEventListener('controllerchange', () => {
      if (hadController && !hasReloaded) {
        hasReloaded = true;
        window.location.reload();
      }
    });

    navigator.serviceWorker
      .register('/sw.js', { updateViaCache: 'none' })
      .then((reg) => {
        void reg.update();
      })
      .catch((err) => {
        console.debug('ServiceWorker registration error:', err);
      });
  });
}
