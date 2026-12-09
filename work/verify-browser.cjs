const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { spawn } = require('node:child_process');
const { pathToFileURL } = require('node:url');
const { createHash } = require('node:crypto');
const temp = fs.realpathSync(require('node:os').tmpdir());
const root = path.resolve(__dirname, '..'), profile = fs.mkdtempSync(path.join(temp,'shunshi-legacy-ui-'));
const backup = path.resolve(root,'..','index.html');
const backupHash = () => fs.existsSync(backup)?createHash('sha256').update(fs.readFileSync(backup)).digest('hex'):null;
const originalHash = backupHash();
const portFile=path.join(profile,'DevToolsActivePort');
if(fs.existsSync(portFile))fs.unlinkSync(portFile);
const edge = spawn('C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe', [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check', '--disable-background-networking',
  '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank'
], { windowsHide:true, stdio:'ignore' });
const delay = ms => new Promise(resolve=>setTimeout(resolve,ms));
let ws, seq=0, pending=new Map(), errors=[];
function command(method,params={}) { return new Promise((resolve,reject)=>{const id=++seq;pending.set(id,{resolve,reject});ws.send(JSON.stringify({id,method,params}));}); }
async function run(expression) { const r=await command('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true,userGesture:true});if(r.exceptionDetails)throw Error(r.exceptionDetails.text+JSON.stringify(r.exceptionDetails.exception));return r.result.value; }
async function screenshot(name,width,height,mobile){
  await command('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor:1,mobile});
  await delay(200);
  const image=await command('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
  if (process.env.SHUNSHI_CAPTURE_PREVIEWS==='1') fs.writeFileSync(path.join(root,'outputs',name),Buffer.from(image.data,'base64'));
}
async function load(){
  await command('Page.navigate',{url:pathToFileURL(path.join(root,'outputs','顺时-交互原型.html')).href});
  for(let i=0;i<60;i++){await delay(100);const ready=await run(`document.readyState==='complete'&&document.getElementById('nextTitle')?.textContent.length>0`);if(ready)return;}
  throw Error('Page load timeout');
}
(async()=>{
 try {
  let port;for(let i=0;i<100;i++){await delay(100);try{port=Number(fs.readFileSync(path.join(profile,'DevToolsActivePort'),'utf8').split('\n')[0]);if(port)break;}catch{}}
  if(!port)throw Error('Edge did not start');
  const pages=await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  ws=new WebSocket(pages.find(p=>p.type==='page').webSocketDebuggerUrl);
  await new Promise((resolve,reject)=>{ws.addEventListener('open',resolve,{once:true});ws.addEventListener('error',reject,{once:true});});
  ws.addEventListener('message',event=>{const m=JSON.parse(event.data);if(m.id){const p=pending.get(m.id);if(!p)return;pending.delete(m.id);if(m.error)p.reject(Error(JSON.stringify(m.error)));else p.resolve(m.result);}else if(m.method==='Runtime.exceptionThrown')errors.push(m.params.exceptionDetails);});
  await command('Runtime.enable');await command('Page.enable');await command('Emulation.setTimezoneOverride',{timezoneId:'Asia/Shanghai'});
  await command('Page.addScriptToEvaluateOnNewDocument',{source:`{const OriginalDate=Date;const fixed=1792804320000;globalThis.Date=class extends OriginalDate{constructor(...args){super(...(args.length?args:[fixed]));}static now(){return fixed;}};}`});
  await command('Emulation.setDeviceMetricsOverride',{width:1280,height:1050,deviceScaleFactor:1,mobile:false});
  if(!fs.existsSync(path.join(root,'outputs','顺时-交互原型.html'))){
    await command('Page.navigate',{url:pathToFileURL(path.join(root,'work/android-src/assets/index.html')).href});
    for(let i=0;i<50&&!await run('!!window.nativeStateChanged');i++)await delay(100);
    assert(await run("!window.ShunshiAndroid && document.querySelector('#t0').textContent.includes('物理实验')"));
    for(const width of [360,390,1280]){
      await command('Emulation.setDeviceMetricsOverride',{width,height:850,deviceScaleFactor:1,mobile:width<500});
      assert(await run('document.documentElement.scrollWidth<=innerWidth'));
    }
    assert.equal(errors.length,0);console.log('PASS submitted offline page, desktop/mobile layout and browser fallback');
    return;
  }
  await load();
  await run(`localStorage.clear();true`);await load();
  assert(await run(`document.getElementById('nextTitle').textContent.includes('示例')`));
  assert(await run(`document.getElementById('view-settings').hidden`));
  console.log('PASS page loads, sample tasks and native-feature boundaries are visible');
  await screenshot('顺时-桌面预览.png',1280,1050,false);
  await screenshot('顺时-手机预览.png',390,1000,true);
  assert(await run(`document.documentElement.scrollWidth<=innerWidth`));
  await command('Emulation.setDeviceMetricsOverride',{width:320,height:850,deviceScaleFactor:1,mobile:true});
  assert(await run(`document.documentElement.scrollWidth<=innerWidth`));
  await command('Emulation.setDeviceMetricsOverride',{width:390,height:1000,deviceScaleFactor:1,mobile:true});
  console.log('PASS 390px mobile layout has no horizontal overflow');
  await run(`document.getElementById('addBtn').click();true`);
  assert(await run(`getComputedStyle(document.getElementById('startField')).display==='none'`));
  await run(`document.querySelector('[data-close="taskDialog"]').click();true`);
  await run(`document.getElementById('addBtn').click();document.getElementById('taskTitle').value='准备周末阅读计划';document.getElementById('taskDuration').value='45';document.getElementById('taskForm').requestSubmit();true`);
  assert(await run(`!document.getElementById('taskDialog').open&&JSON.parse(localStorage.getItem('shunshi-prototype-v1')).tasks.some(t=>t.title==='准备周末阅读计划'&&t.start===null)`));
  console.log('PASS adding a task persists without scheduling it');
  const before=await run(`localStorage.getItem('shunshi-prototype-v1')`);
  await run(`document.getElementById('planBtn').click();true`);
  assert(await run(`document.getElementById('planDialog').open&&document.getElementById('planRows').textContent.includes('准备周末阅读计划')`));
  assert.equal(await run(`localStorage.getItem('shunshi-prototype-v1')`),before);
  await run(`document.querySelector('[data-close="planDialog"]').click();true`);
  assert.equal(await run(`localStorage.getItem('shunshi-prototype-v1')`),before);
  console.log('PASS preview and cancellation do not modify tasks');
  await run(`document.getElementById('planBtn').click();document.getElementById('applyPlan').click();true`);
  const after=JSON.parse(await run(`localStorage.getItem('shunshi-prototype-v1')`));
  assert(after.tasks.find(t=>t.title==='准备周末阅读计划').start!==null);
  assert.equal(after.tasks.find(t=>t.kind==='fixed').start,JSON.parse(before).tasks.find(t=>t.kind==='fixed').start);
  console.log('PASS confirmed plan updates flexible tasks and preserves fixed events');
  await run(`document.querySelector('[data-view="settings"]').click();document.getElementById('undoBtn').click();true`);
  assert.equal(await run(`localStorage.getItem('shunshi-prototype-v1')`),before);
  console.log('PASS undo restores the previous task state');
  await run(`document.querySelector('[data-view="today"]').click();document.getElementById('postponeNext').click();true`);
  assert(await run(`document.getElementById('planDialog').open`));
  assert.equal(await run(`localStorage.getItem('shunshi-prototype-v1')`),before);
  await run(`document.getElementById('applyPlan').click();true`);
  assert(await run(`JSON.parse(localStorage.getItem('shunshi-prototype-v1')).tasks.find(t=>t.title.startsWith('整理')).start===${JSON.parse(before).tasks.find(t=>t.title.startsWith('整理')).start+15*60000}`));
  console.log('PASS postpone also requires preview confirmation');
  const priorNext=await run(`document.getElementById('nextTitle').textContent`);
  await run(`document.getElementById('completeNext').click();true`);
  assert.notEqual(await run(`document.getElementById('nextTitle').textContent`),priorNext);
  assert(await run(`JSON.parse(localStorage.getItem('shunshi-prototype-v1')).tasks.some(t=>t.done)`));
  console.log('PASS completing the next task updates the main card and widget');
  await run(`document.getElementById('addBtn').click();document.getElementById('taskTitle').value='<img src=x onerror=alert(1)>';document.getElementById('taskForm').requestSubmit();true`);
  assert.equal(await run(`document.querySelectorAll('img').length`),0);
  console.log('PASS user-entered markup is rendered as text');
  await run(`document.querySelector('[data-view="tasks"]').click();document.querySelectorAll('[data-edit]')[document.querySelectorAll('[data-edit]').length-1].click();document.getElementById('deleteTask').click();true`);
  assert(await run(`document.getElementById('deleteDialog').open`));
  await run(`document.getElementById('confirmDelete').click();true`);
  assert(await run(`!document.getElementById('deleteDialog').open&&!document.getElementById('taskDialog').open`));
  console.log('PASS deletion requires an explicit confirmation');
  const persisted=await run(`localStorage.getItem('shunshi-prototype-v1')`);
  await load();assert.equal(await run(`localStorage.getItem('shunshi-prototype-v1')`),persisted);
  console.log('PASS saved tasks survive reload');
  await run(`document.querySelector('[data-view="settings"]').click();document.getElementById('prefStart').value='20:00';document.getElementById('prefEnd').value='09:00';document.getElementById('prefsForm').requestSubmit();true`);
  assert.equal(JSON.parse(await run(`localStorage.getItem('shunshi-prototype-v1')`)).prefs.start,'09:00');
  console.log('PASS invalid available-time ranges are rejected');
  const downloads=path.join(__dirname,'downloads');fs.mkdirSync(downloads,{recursive:true});
  await command('Browser.setDownloadBehavior',{behavior:'allow',downloadPath:downloads});
  await run(`document.getElementById('exportCalendar').click();document.getElementById('exportJson').click();true`);
  for(let i=0;i<30;i++){await delay(100);if(fs.existsSync(path.join(downloads,'顺时-日程.ics'))&&fs.existsSync(path.join(downloads,'顺时-备份.json')))break;}
  const ics=fs.readFileSync(path.join(downloads,'顺时-日程.ics'),'utf8');assert(ics.startsWith('BEGIN:VCALENDAR\r\n'));assert(ics.includes('DTSTART:'));assert(!ics.includes(`SUMMARY:${priorNext}`));
  for(const line of ics.split('\r\n'))assert(Buffer.byteLength(line,'utf8')<=75);
  assert.equal(JSON.parse(fs.readFileSync(path.join(downloads,'顺时-备份.json'),'utf8')).version,1);
  console.log('PASS calendar and backup downloads contain valid exported data');
  assert.equal(errors.length,0,JSON.stringify(errors));console.log('PASS no browser JavaScript errors');
  // Leave the final captures showing only the clean example dataset.
  await run(`localStorage.clear();true`);await load();
  await screenshot('顺时-手机预览.png',390,1000,true);
  await screenshot('顺时-桌面预览.png',1280,1050,false);
  assert.equal(backupHash(),originalHash);
  console.log('PASS historical prototype desktop/mobile previews and original backup integrity');
 } finally {
  try { if(ws?.readyState===1)await command('Browser.close'); }catch{}
  ws?.close();edge.kill();
  const absolute=path.resolve(profile);
  if(path.dirname(absolute)===temp&&path.basename(absolute).startsWith('shunshi-legacy-ui-')){
    try{fs.rmSync(absolute,{recursive:true,force:true,maxRetries:2});}catch{}
  }
 }
})().catch(e=>{console.error(e.stack);process.exitCode=1;});
