'use strict';
const http = require('node:http'), fs = require('node:fs'), path = require('node:path');
const {chromium} = require('playwright-core');
const assert = require('node:assert/strict');
(async () => {
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH});
  const desktop = await browser.newPage(), phone = await browser.newPage(), remote = await browser.newPage();
  let online = true, calls = 0;
  const server = http.createServer(async (req,res)=>{
    try {
      const url = new URL(req.url,'http://127.0.0.1');
      if (!url.pathname.startsWith('/lan/')) {
        const file = url.pathname === '/android' ? 'cikti/android.html' :
          path.join('kaynak/web',url.pathname==='/' ? 'index.html' : url.pathname);
        if (!fs.existsSync(file)) {res.writeHead(404);return res.end();}
        res.setHeader('content-type',file.endsWith('.html')?'text/html; charset=utf-8':file.endsWith('.js')?'application/javascript':'application/octet-stream');
        return res.end(fs.readFileSync(file));
      }
      if (!online || req.headers['x-lan-key'] !== 'SYNTHETIC') {res.writeHead(503);return res.end();}
      if (url.pathname === '/lan/ping') return res.end(JSON.stringify({app:'mahzen'}));
      const chunks=[];for await (const c of req) chunks.push(c);
      const body = url.pathname === '/lan/events' ? JSON.stringify({app:'mahzen',op:'waitRevision',since:url.searchParams.get('since')}) : Buffer.concat(chunks).toString();
      const rid=String(++calls);
      const reply=await desktop.evaluate(async ({rid,body})=>{
        await window.__lanReq(rid,body);
        const reply = window.testReplies[rid]; delete window.testReplies[rid];return reply;
      },{rid,body});
      res.end(reply);
    } catch {res.writeHead(500);res.end();}
  });
  try {
    await new Promise(r=>server.listen(0,'127.0.0.1',r));
    const port=server.address().port, base='http://127.0.0.1:'+port;
    for (const page of [desktop,phone,remote]) {
      await page.route('**/*',r=>new URL(r.request().url()).hostname==='127.0.0.1'?r.continue():r.abort());
      await page.addInitScript(()=>localStorage.setItem('mahzenEmu','http://127.0.0.1'));
    }
    await desktop.addInitScript(()=>{
      window.testReplies={};window.mahzenLanReply=(id,v)=>window.testReplies[id]=v;
      window.mahzenLanHttp=()=>{};window.mahzenLanInfo=()=>'{"on":false}';
    });
    if (process.env.MAHZEN_ANDROID_PROBE === '1') {
      await phone.exposeFunction('androidLanRequest', async request => {
        const {spawn} = require('node:child_process');
        const url = new URL(request.url);
        if (url.origin !== base || !url.pathname.startsWith('/lan/')) throw Error('unexpected test destination');
        url.hostname = '10.0.2.2';
        return new Promise((resolve,reject)=>{
          const proc=spawn('adb',['shell','-T','CLASSPATH=/data/local/tmp/mahzen-probe.jar:/data/local/tmp/mahzen-candidate.apk',
            'app_process','/','com.mahzen.test.LanProbe'],{stdio:['pipe','pipe','inherit']});
          const chunks=[];
          proc.stdout.on('data',c=>chunks.push(c));
          proc.once('error',reject);
          proc.once('close',code=>{
            if(code) return reject(Error('Android transport exited '+code));
            try {resolve(JSON.parse(Buffer.concat(chunks).toString()));} catch(e){reject(e);}
          });
          proc.stdin.end(JSON.stringify({...request,url:url.href})+'\n');
        });
      });
    }
    await phone.addInitScript(()=>{
      window.Android={lanHttp:async(id,method,url,body,ms,key)=>{
        try {
          if(window.androidLanRequest) {
            window.__lanCb(id,await window.androidLanRequest({method,url,body,ms,key}));return;
          }
          const r=await fetch(url,{method,headers:{'X-Lan-Key':key},body:body||undefined,signal:AbortSignal.timeout(ms)});
          window.__lanCb(id,{status:r.status,body:await r.text()});
        }catch{window.__lanCb(id,{status:0,body:''});}
      }};
    });
    await Promise.all([desktop.goto(base),phone.goto(base+'/android'),remote.goto(base)]);
    for(const page of [desktop,phone,remote])await page.waitForFunction(()=>typeof titles !== 'undefined' && titles.length && window.LanCore);
    const masterData=await desktop.evaluate(async()=>{await setMaster('synthetic-password');return master;});
    await phone.evaluate(async m=>adoptMaster(m,await checkMaster(m,'synthetic-password')),masterData);
    await phone.evaluate(port=>localStorage.setItem('mahzenWifi',JSON.stringify({auto:true,pairs:[{app:'mahzen',hosts:['127.0.0.1'],port,key:'SYNTHETIC',name:'test'}]})),port);
    async function edit(page,name){await page.evaluate(async name=>{
      let rec=people.find(p=>p.id==='sample');if(!rec){rec={id:'sample',created:Date.now()};people.push(rec);}
      Object.assign(rec,{name,updated:Date.now()});await putIn('people',rec);
    },name);}
    async function received(page,name){await page.waitForFunction(name=>people.some(p=>p.id==='sample'&&p.name===name),name,{timeout:25000});}
    await edit(phone,'Ada');await received(desktop,'Ada');
    await edit(desktop,'Adu');await received(phone,'Adu');
    console.log('LAN both directions passed');
    online=false;
    await edit(phone,'Adi');
    await phone.reload();await phone.locator('#lockPw').fill('synthetic-password');
    await received(phone,'Adi');
    online=true;
    await received(desktop,'Adi');
    console.log('Disconnected edit persisted across restart and delivered after LAN recovery');
    const email='synthetic'+Date.now()+'@example.test';
    for (const [i,page] of [desktop,phone,remote].entries()){
      await page.evaluate(async ({i,email,masterData})=>{
        if (!AUTH_URL.startsWith('http://127.0.0.1:9099/') || !FS_URL.startsWith('http://127.0.0.1:8085/')) throw Error('emulator required');
        const password='synthetic-password';
        if(i===2) await adoptMaster(masterData,await checkMaster(masterData,password));
        const auth=await authCall(i?'signInWithPassword':'signUp',email,password,'demo');
        sync={...auth,email,apiKey:'demo',projectId:'demo-mahzen'};
        if(!i)await putRemoteMaster();
        await saveSync();
      },{i,email,masterData});
    }
    online=false;
    await edit(phone,'Ado');
    await phone.waitForFunction(()=>pushed.people_sample===people.find(p=>p.id==='sample').updated);
    await remote.evaluate(()=>runSync());
    await received(remote,'Ado');
    online=true;
    await edit(desktop,'Ade');
    await received(phone,'Ade');
    console.log('LAN loss triggered Firebase delivery to another authorized device; LAN resumed');
    assert(calls>2);
  } finally {await browser.close();server.closeAllConnections();server.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
