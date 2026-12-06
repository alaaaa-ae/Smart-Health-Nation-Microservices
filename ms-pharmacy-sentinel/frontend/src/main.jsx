import React from 'react';
import { createRoot } from 'react-dom/client';
import '@fontsource-variable/inter';
import './shared/styles/base.css';
import App from './app/App';

createRoot(document.getElementById('root')).render(<App />);
