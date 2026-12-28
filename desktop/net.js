// Сеть для мультиплеера (без интернета): TCP — игра, UDP — поиск комнат в локальной сети.
// Тот же протокол, что и в NetCore.java на Android.
const net = require('net');
const dgram = require('dgram');
const os = require('os');

const TCP_PORT = 47778, UDP_PORT = 47777, MAX_LINE = 4096, MAX_CONNS = 8;

function addresses() {
  const ips = [], casts = ['255.255.255.255'];
  for (const list of Object.values(os.networkInterfaces())) {
    for (const a of list || []) {
      if (a.internal || (a.family !== 'IPv4' && a.family !== 4)) continue;
      ips.push(a.address);
      const ip = a.address.split('.').map(Number), m = a.netmask.split('.').map(Number);
      casts.push(ip.map((v, i) => (v | (~m[i] & 255))).join('.'));
    }
  }
  ips.sort((x, y) => y.startsWith('192.168.') - x.startsWith('192.168.'));
  return { ips, casts: [...new Set(casts)] };
}

function createNet(emit) {
  let session = null;                  // всё, что открыто сейчас; после close старые события молчат
  let finder = null;

  const fire = (s, ev) => { if (s === session) emit(JSON.stringify(ev)); };

  function netClose() {
    netStopFind();
    const s = session; session = null;
    if (!s) return;
    if (s.server) s.server.close();
    if (s.udp) { try { s.udp.close(); } catch (e) {} }
    clearInterval(s.beat);
    for (const c of s.conns.values()) c.end(), setTimeout(() => c.destroy(), 300);
    s.conns.clear();
  }

  function newSession() {
    netClose();
    const s = { conns: new Map(), nextId: 1, info: { name: '?', n: 1, busy: false }, port: TCP_PORT };
    s.beat = setInterval(() => { for (const c of s.conns.values()) if (!c.connecting) c.write('\n'); }, 2000);
    session = s;
    return s;
  }

  function wire(s, sock, id) {
    let buf = '';
    s.conns.set(id, sock);
    sock.setEncoding('utf8');
    sock.setNoDelay(true);
    sock.setTimeout(8000, () => sock.destroy());        // тишина 8 с — связь потеряна
    sock.on('data', d => {
      buf += d;
      let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, i); buf = buf.slice(i + 1);
        if (line.length > MAX_LINE) return sock.destroy();
        if (line) fire(s, { e: 'msg', id, d: line });
      }
      if (buf.length > MAX_LINE) sock.destroy();
    });
    sock.on('error', () => {});
    sock.on('close', () => { if (s.conns.get(id) === sock) { s.conns.delete(id); fire(s, { e: 'close', id }); } });
  }

  function netHost() {
    const s = newSession();
    const server = net.createServer(sock => {
      if (s !== session || s.conns.size >= MAX_CONNS) return sock.destroy();
      const id = s.nextId++;
      wire(s, sock, id);
      fire(s, { e: 'open', id });
    });
    s.server = server;
    let retried = false;
    server.on('error', () => {
      if (!retried) { retried = true; server.listen(0); } else fire(s, { e: 'err', m: 'listen' });
    });
    server.on('listening', () => {
      s.port = server.address().port;
      fire(s, { e: 'hosted', ips: addresses().ips, port: s.port });
    });
    server.listen(TCP_PORT);

    const udp = dgram.createSocket({ type: 'udp4', reuseAddr: true });
    s.udp = udp;
    udp.on('error', () => {});                          // без поиска всё равно можно войти по IP
    udp.on('message', (msg, from) => {
      if (msg.toString() !== 'GFT?1') return;
      const i = s.info;
      udp.send(`GFT1|${s.port}|${i.n}|${i.busy ? 1 : 0}|${i.name}`, from.port, from.address, () => {});
    });
    udp.bind(UDP_PORT);
  }

  function netInfo(name, n, busy) {
    if (session) session.info = { name: String(name).replace(/\|/g, ''), n: n | 0, busy: !!busy };
  }

  function netFind() {
    netStopFind();
    const f = { udp: dgram.createSocket('udp4') };
    finder = f;
    f.udp.on('error', () => {});
    f.udp.on('message', (msg, from) => {
      const p = msg.toString().split('|');
      if (finder !== f || p[0] !== 'GFT1' || p.length < 5) return;
      emit(JSON.stringify({ e: 'found', ip: from.address, port: +p[1] | 0, n: +p[2] | 0, busy: p[3] === '1', name: p[4].slice(0, 20) }));
    });
    f.udp.bind(0, () => {
      if (finder !== f) return;
      f.udp.setBroadcast(true);
      const ask = () => { for (const a of addresses().casts) f.udp.send('GFT?1', UDP_PORT, a, () => {}); };
      ask();
      f.timer = setInterval(ask, 1000);
    });
  }

  function netStopFind() {
    const f = finder; finder = null;
    if (!f) return;
    clearInterval(f.timer);
    try { f.udp.close(); } catch (e) {}
  }

  function netJoin(ip, port) {
    const s = newSession();
    if (!net.isIPv4(String(ip))) return fire(s, { e: 'err', m: 'ip' });
    const sock = net.connect({ host: String(ip), port: (port | 0) || TCP_PORT });
    const guard = setTimeout(() => sock.destroy(), 6000);
    wire(s, sock, 0);
    sock.once('connect', () => { clearTimeout(guard); fire(s, { e: 'open', id: 0 }); });
    sock.once('close', () => clearTimeout(guard));
  }

  function netSend(id, str) {
    const c = session && session.conns.get(id | 0);
    if (!c || c.connecting) return;
    if (c.writableLength > 262144) return c.destroy();  // собеседник не читает
    c.write(String(str).replace(/\n/g, ' ') + '\n');
  }

  return { netHost, netInfo, netFind, netStopFind, netJoin, netSend, netClose };
}

module.exports = { createNet };
