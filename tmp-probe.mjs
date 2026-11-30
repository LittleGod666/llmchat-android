import net from 'node:net';
const s = net.connect(5037, '127.0.0.1', () => {
  console.log('TCP_CONNECTED');
  s.write('000chost:version');
});
s.on('data', (d) => console.log('DATA:', JSON.stringify(d.toString())));
s.on('end', () => console.log('EOF(对端关闭)'));
s.on('error', (e) => console.log('ERR:', e.message));
setTimeout(() => { s.destroy(); process.exit(0); }, 5000);
