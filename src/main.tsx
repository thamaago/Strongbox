import { createRoot } from 'react-dom/client';
import App from './ui/App';
import { installPasskeyBridge, isPasskeyBoot } from './services/passkeyBridge';

if (isPasskeyBoot()) {
  // Mode headless: PasskeyActivity (native) memuat app dengan ?passkey lalu
  // memanggil window.strongboxPasskey. Tak perlu UI penuh — cukup pasang
  // jembatan. (Verifikasi end-to-end tetap butuh perangkat; lihat PasskeyActivity.)
  installPasskeyBridge();
} else {
  createRoot(document.getElementById('root')!).render(<App />);
}
