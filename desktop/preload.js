// Мостик между игрой и сетью: игра видит window.desktopNet с тем же набором команд, что и на Android.
const { contextBridge, ipcRenderer } = require('electron');

const call = m => (...args) => ipcRenderer.send('net', m, args);
let listener = null;
ipcRenderer.on('net', (e, json) => { if (listener) listener(json); });

contextBridge.exposeInMainWorld('desktopNet', {
  netHost: call('netHost'), netInfo: call('netInfo'), netFind: call('netFind'), netStopFind: call('netStopFind'),
  netJoin: call('netJoin'), netSend: call('netSend'), netClose: call('netClose'),
  onNet: fn => { listener = fn; }
});
