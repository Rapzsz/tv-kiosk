// Server manajemen TV Kiosk. Tanpa dependency, butuh Node 14+.
// Jalankan: ADMIN_TOKEN=rahasia DEVICE_KEY=kuncitv node server.js
const http = require('http'), fs = require('fs');
const PORT = process.env.PORT || 3000;
const ADMIN = process.env.ADMIN_TOKEN || 'admin';
const KEY = process.env.DEVICE_KEY || '';
const FILE = process.env.DATA_FILE || 'data.json';

let db = { global: { url: '', reload: 0, reboot: 0 }, devices: {} };
try { db = JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch (e) {}
let tm;
const save = () => { clearTimeout(tm); tm = setTimeout(() => fs.writeFile(FILE, JSON.stringify(db), () => {}), 3000); };
const send = (res, code, body, type) => {
  res.writeHead(code, { 'Content-Type': type || 'application/json' });
  res.end(typeof body === 'string' ? body : JSON.stringify(body));
};
const read = req => new Promise(r => {
  let b = '';
  req.on('data', c => { b += c; if (b.length > 1e5) req.destroy(); });
  req.on('end', () => { try { r(JSON.parse(b || '{}')); } catch (e) { r({}); } });
});

const PAGE = `<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>TV Kiosk</title>
<style>body{font:14px system-ui;margin:16px;background:#111;color:#eee}table{border-collapse:collapse;width:100%}td,th{border-bottom:1px solid #333;padding:6px;text-align:left}.on{color:#4c4}.off{color:#c44}button,input{font:inherit;padding:4px 8px;margin:2px}</style>
<h2>TV Kiosk</h2>
<div><input id=f placeholder="cari nama/ID"> <input id=u size=40 placeholder="URL baru (https://...)">
<button data-id=all data-t=set_url>Set URL semua</button>
<button data-id=all data-t=reload>Reload semua</button>
<button data-id=all data-t=reboot>Reboot semua</button></div>
<p id=s></p><table id=t></table>
<script>
var T=sessionStorage.t||(sessionStorage.t=prompt('Admin token'));
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return '&#'+c.charCodeAt(0)+';'})}
function api(p,o){o=o||{};o.headers={'X-Admin':T,'Content-Type':'application/json'};
  return fetch(p,o).then(function(r){if(r.status==401){sessionStorage.removeItem('t');location.reload()}return r.json()})}
function load(){api('/api/devices').then(function(d){
  var q=document.getElementById('f').value.toLowerCase(),now=Date.now(),on=0,h='<tr><th>Nama<th>ID<th>URL<th>Status<th>Terakhir<th>Aksi</tr>';
  d.sort(function(a,b){return String(a.name).localeCompare(String(b.name),undefined,{numeric:true})});
  d.forEach(function(x){
    var up=x.last&&now-x.last<150000; if(up)on++;
    if(q&&(String(x.name)+x.id).toLowerCase().indexOf(q)<0)return;
    var st=up?(x.ok?'<span class=on>online</span>':'<span class=off>online, error: '+esc(x.err)+'</span>'):'<span class=off>offline</span>';
    h+='<tr><td>'+esc(x.name)+'<td>'+esc(x.id)+'<td>'+esc(x.url)+'<td>'+st+'<td>'+(x.last?new Date(x.last).toLocaleString():'-')+
       '<td><button data-id="'+esc(x.id)+'" data-t=reload>Reload</button><button data-id="'+esc(x.id)+'" data-t=set_url>Set URL</button>'+(x.owner?'<button data-id="'+esc(x.id)+'" data-t=reboot>Reboot</button>':'')+'</tr>';
  });
  document.getElementById('t').innerHTML=h;
  document.getElementById('s').textContent=on+' online dari '+d.length+' TV';
})}
document.body.addEventListener('click',function(e){
  var b=e.target; if(!b.dataset||!b.dataset.t)return;
  var body={scope:b.dataset.id,type:b.dataset.t};
  if(body.type=='set_url')body.url=document.getElementById('u').value;
  if(body.type=='reboot'&&!confirm('Reboot?'))return;
  api('/api/action',{method:'POST',body:JSON.stringify(body)}).then(load);
});
document.getElementById('f').oninput=load;
load();setInterval(load,15000);
</script>`;

http.createServer(async (req, res) => {
  try {
    if (req.method === 'GET' && req.url === '/') return send(res, 200, PAGE, 'text/html; charset=utf-8');

    if (req.url === '/api/hb' && req.method === 'POST') {
      if (KEY && req.headers['x-key'] !== KEY) return send(res, 401, {});
      const b = await read(req);
      if (!b.id) return send(res, 400, {});
      const d = db.devices[b.id] || (db.devices[b.id] = { url: '', reload: 0, reboot: 0 });
      Object.assign(d, { name: b.name, cur: b.url, ok: b.ok, err: b.err, owner: b.owner, ver: b.ver, last: Date.now() });
      save();
      return send(res, 200, {
        url: d.url || db.global.url,
        reload: db.global.reload + d.reload,
        reboot: db.global.reboot + d.reboot
      });
    }

    if (req.url.startsWith('/api/')) {
      if (req.headers['x-admin'] !== ADMIN) return send(res, 401, {});
      if (req.url === '/api/devices')
        return send(res, 200, Object.entries(db.devices).map(([id, d]) =>
          ({ id, name: d.name, url: d.url || db.global.url || d.cur, ok: d.ok, err: d.err, owner: d.owner, last: d.last })));
      if (req.url === '/api/action' && req.method === 'POST') {
        const b = await read(req);
        const t = b.scope === 'all' ? db.global : db.devices[b.scope];
        if (!t) return send(res, 404, {});
        if (b.type === 'reload') t.reload++;
        else if (b.type === 'reboot') t.reboot++;
        else if (b.type === 'set_url' && /^https?:\/\//.test(b.url || '')) {
          t.url = b.url;
          if (b.scope === 'all') Object.values(db.devices).forEach(d => { d.url = ''; });
        } else return send(res, 400, {});
        save();
        return send(res, 200, { ok: 1 });
      }
    }
    send(res, 404, {});
  } catch (e) { send(res, 500, {}); }
}).listen(PORT, () => console.log('Dashboard: http://0.0.0.0:' + PORT));
