import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import { createUserManager, SessionProvider } from './lib/auth';
import './styles.css';

const root = document.getElementById('root');
if (root) {
  createRoot(root).render(
    <StrictMode>
      <SessionProvider manager={createUserManager()}>
        <App />
      </SessionProvider>
    </StrictMode>,
  );
}
