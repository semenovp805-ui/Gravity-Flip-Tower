// Обёртка для компьютера: открывает игру (папка game/) в собственном окне, без браузера.
const { app, BrowserWindow, Menu, screen } = require('electron');
const path = require('path');

if (!app.requestSingleInstanceLock()) app.quit();          // второй запуск не плодит окна

let win;
function createWindow() {
  const { height } = screen.getPrimaryDisplay().workAreaSize;
  const h = Math.min(900, height - 60), w = Math.round(h * 9 / 16);   // портретное окно как на телефоне
  win = new BrowserWindow({
    width: w, height: h, minWidth: 320, minHeight: 480,
    backgroundColor: '#000000', title: 'Gravity Flip Tower',
    autoHideMenuBar: true,
    webPreferences: { contextIsolation: true, sandbox: true, backgroundThrottling: true }
  });
  Menu.setApplicationMenu(null);
  win.loadFile(path.join(__dirname, 'game', 'index.html'));
  // F11 — полный экран, Esc — выйти из него
  win.webContents.on('before-input-event', (e, i) => {
    if (i.type !== 'keyDown') return;
    if (i.key === 'F11') { win.setFullScreen(!win.isFullScreen()); e.preventDefault(); }
    else if (i.key === 'Escape' && win.isFullScreen()) { win.setFullScreen(false); }
  });
  // внешние ссылки — никуда не пускаем
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
}
app.whenReady().then(createWindow);
app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
app.on('window-all-closed', () => app.quit());
