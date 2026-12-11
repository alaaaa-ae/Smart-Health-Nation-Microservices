import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import './index.css';
import App from './App';
import { ensureSignedIn } from './auth/oidc';

function renderApp() {
  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <App />
    </StrictMode>
  );
}

// With OIDC configured, an unauthenticated visitor is sent to G1 before anything renders.
ensureSignedIn()
  .then((signedIn) => {
    if (signedIn) renderApp();
  })
  .catch((error) => {
    console.error('Connexion impossible', error);
    renderApp(); // the pages show "Session non authentifiée" rather than a blank screen
  });
