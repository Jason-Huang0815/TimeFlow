const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const path = require('node:path');
const legacyPage = path.join(__dirname, '../outputs/顺时-交互原型.html');
const html = fs.readFileSync(fs.existsSync(legacyPage)?legacyPage:path.join(__dirname,'android-src/assets/index.html'),'utf8');
const context = { Date, Number, Math, Infinity };
vm.createContext(context);
vm.runInContext(html.match(/<script id="scheduler-core">([\s\S]*?)<\/script>/)[1], context);
const C = context.ScheduleCore, M = C.minute;
const now = new Date(2026, 9, 24, 9, 1).getTime();
const time = (hour, minute = 0, day = 24) => new Date(2026, 9, day, hour, minute).getTime();
const prefs = { start: '09:00', end: '18:00', breakMinutes: 10 };
let count = 0;
function test(name, fn) { fn(); count++; console.log('PASS ' + name); }
const task = (id, extra = {}) => ({ id, title: id, kind: 'flex', start: null, duration: 30, priority: 2, deadline: null, done: false, createdAt: 0, ...extra });
test('Fixed events and ongoing tasks remain unchanged', () => {
  const tasks = [task('fixed', { kind: 'fixed', start: time(10) }), task('active', { start: time(9), duration: 30 }), task('new')];
  const copy = JSON.stringify(tasks), plan = C.plan(tasks, prefs, now);
  assert.equal(JSON.stringify(tasks), copy);
  assert(plan.kept.includes('fixed') && plan.kept.includes('active'));
  assert.equal(plan.assignments[0].start, time(10, 40));
});
test('Deadlines take precedence, with priority breaking ties', () => {
  const result = C.plan([task('low', { priority: 1 }), task('high', { priority: 3 }), task('urgent', { deadline: time(10) })], prefs, now);
  assert.equal(result.assignments.map(a=>a.id).join(','), 'urgent,high,low');
  assert.equal(result.assignments[0].start, time(9, 5));
});
test('Unplaceable tasks are reported, and expired deadlines are explicit', () => {
  const result = C.plan([task('long', { duration: 720 }), task('late', { deadline: now - M })], prefs, now);
  assert.equal(result.assignments.length, 0);
  assert.equal(result.failures.length, 2);
  assert(result.failures.find(f=>f.id==='late').reason.includes('超过'));
});
test('Next task favors currently active over future, excluding done and expired', () => {
  const tasks = [task('future', { start: time(10) }), task('active', { start: time(9) }), task('expired', { start: time(8) }), task('done', { start: time(9), done: true })];
  assert.equal(C.next(tasks, now).id, 'active');
  assert.equal(C.next([tasks[2], tasks[3]], now), null);
});
test('Fixed overlaps are visible; expired ordinary tasks can be rescheduled', () => {
  const result = C.plan([task('one', { kind:'fixed', start:time(10), duration:60 }), task('two', { kind:'fixed', start:time(10,30) }), task('expired', { start:time(8) })], prefs, now);
  assert.equal(result.warnings.length, 1);
  assert(result.assignments.some(a=>a.id==='expired'));
});
if (fs.existsSync(legacyPage)) test('Legacy postpone is a preview operation and cannot move fixed tasks', () => {
  const tasks = [task('flex', { start:time(10) }), task('fixed', { kind:'fixed', start:time(11) })];
  const result = C.postpone(tasks, 'flex', now);
  assert.equal(result.target, time(10,15));
  assert.equal(tasks[0].start, time(10));
  assert.equal(C.postpone(tasks, 'fixed', now), null);
});
test('Scheduling stays within seven days, available hours, deadlines and gaps (80 varied cases)', () => {
  for(let iteration=0;iteration<80;iteration++) {
    const tasks = [];
    for(let day=24;day<31;day++) tasks.push(task('fixed'+day, {kind:'fixed', start:time(12,0,day), duration:60}));
    for(let i=0;i<20;i++) tasks.push(task('t'+i, {duration:15+((i*7+iteration*3)%24)*5, priority:1+i%3, deadline:i%3===0?time(17,0,24+i%5):null, createdAt:i}));
    const plan=C.plan(tasks, prefs, now), byId=new Map(tasks.map(t=>[t.id,t]));
    const all=[...tasks.filter(t=>t.kind==='fixed').map(t=>({id:t.id,start:t.start,end:C.endOf(t)})), ...plan.assignments.map(a=>({id:a.id,start:a.start,end:a.start+byId.get(a.id).duration*M}))];
    assert.equal(plan.assignments.length+plan.failures.length,20);
    for(const item of plan.assignments) {
      const t=byId.get(item.id), end=item.start+t.duration*M, startDate=new Date(item.start), endDate=new Date(end);
      assert(item.start>=now && startDate.getDate()<=30);
      assert(startDate.getHours()>=9 && (endDate.getHours()<18 || endDate.getHours()===18 && endDate.getMinutes()===0));
      assert.equal(startDate.getDate(),endDate.getDate());
      if(t.deadline)assert(end<=t.deadline);
      for(const other of all)if(other.id!==item.id)assert(end+10*M<=other.start || other.end+10*M<=item.start);
    }
  }
});
const bundled = fs.readFileSync(path.join(__dirname, 'android-src/assets/index.html'), 'utf8');
vm.runInContext(bundled.match(/<script id="scheduler-core">([\s\S]*?)<\/script>/)[1], context);
test('v3 preview protects early-earned time, checkout, and review bookings', () => {
  const engine = context.ScheduleCore;
  const overdue = task('overdue', {start:time(8), duration:30, checkout_type:null});
  const freeTime = task('completed', {done:true, start:time(9), completedAt:time(9,5), protected_until:time(10)});
  const review = task('review', {start:time(11), duration:35, review_kind:'quiz'});
  const flex = task('remaining', {duration:30});
  const plan = engine.plan([overdue, freeTime, review, flex], prefs, time(9,15));
  assert.deepEqual(Array.from(plan.assignments, item=>item.id), ['remaining']);
  assert(plan.assignments[0].start>=time(10,10));
  assert(plan.kept.includes('review'));
});
test('v3.0.3 places full sigma before fixed anchors and during exam week', () => {
  const core = context.ScheduleCore, flexible = task('target',{duration:40});
  const anchor = task('fixed',{kind:'fixed',start:time(10,10),duration:45});
  const estimates = {target:{mu:40,sigma:10}};
  const options={estimates,mode:'normal'};
  const fixed = core.plan([flexible,anchor],prefs,time(9),null,options).assignments[0];
  assert.equal(fixed.end-fixed.start,50*M);
  assert.equal(fixed.elastic,0);
  const idle = core.plan([flexible],prefs,time(9),null,options).assignments[0];
  assert.equal(idle.end-idle.start,40*M);
  assert.equal(idle.elastic,5);
  const exam = core.plan([flexible],prefs,time(9),null,{...options,mode:'exam'}).assignments[0];
  assert.equal(exam.end-exam.start,50*M);
  const before = task('before',{duration:20}), after = task('after',{duration:15});
  const slots=core.plan([before,after,task('later-class',{kind:'fixed',start:time(10,30),duration:50})],prefs,time(9),
    ['before','after'],{estimates:{before:{mu:20,sigma:5},after:{mu:15,sigma:3}},mode:'normal'}).assignments;
  assert.equal(slots[0].end-slots[0].start,20*M);
  assert.equal(slots[0].elastic,2.5);
  assert.equal(slots[1].end-slots[1].start,18*M);
});
test('v3.1 daytime errands and repeat rejections find nonoverlapping slots',()=>{
  const engine=context.ScheduleCore, print=task('print',{title:'去行政楼打印',location:'行政楼',duration:25});
  const settings={rejected_slots:new Map([['print',[]]])};
  const late=new Date(2026,9,24,21,15).getTime();
  for(let i=0;i<3;i++){
    const slot=engine.plan([print],{start:'08:00',end:'22:45',breakMinutes:10},late,null,settings).assignments[0];
    assert(slot&&new Date(slot.start).getDate()===25&&new Date(slot.end).getHours()<21);
    for(const [a,b] of settings.rejected_slots.get('print'))assert(slot.end<=a||slot.start>=b);
    settings.rejected_slots.get('print').push([slot.start,slot.end]);
  }
  const existing=task('existing',{title:'打印实验报告'});
  assert.equal(engine.duplicateTask([existing],'打印 实验报告！').id,'existing');
  assert.equal(engine.duplicateTask([{...existing,done:true}],'打印实验报告'),null);
  for(const [short,long] of [['计组','计算机组成原理'],['大物','大学物理'],['高数','高等数学'],
    ['计网','计算机网络'],['数电','数字电子技术'],['近现代史','中国近现代史纲要']]){
    assert.equal(engine.duplicateTask([{...existing,title:long+'任务'}],short+'作业')?.id,'existing');
    assert.equal(engine.duplicateTask([{...existing,title:long+'预习'}],short+'作业'),null);
  }
  assert.equal(engine.duplicateTask([{...existing,title:'数字电子技术任务'}],'电数作业'),null);
  const history=[{...existing,done:true,title:'计算机网络任务',actual_duration_min:60},
    {...existing,done:true,title:'计算机网络作业',actual_duration_min:100},
    {...existing,done:true,title:'计算机网络作业',actual_duration_min:400,checkout_type:'emergency_paused'}];
  assert.equal(engine.historicalDuration(history,'计网作业'),80);
  assert.equal(engine.historicalDuration(history,'高数作业'),0);
});
test('v3.1.1 planning avoids daily and weekly resource heat before using the fallback',()=>{
  const engine=context.ScheduleCore, print=task('print',{title:'打印',duration:30});
  const monday=new Date(2026,10,30,9,0,0).getTime();
  const hours={start:'09:00',end:'16:00',breakMinutes:0};
  for(const weekday of [0,1]){
    const day=engine.plan([print],hours,monday,null,{estimates:{print:{mu:30,sigma:0,avoid_contention:[{weekday,hour_bucket:9}]}}});
    assert.equal(new Date(day.assignments[0].start).getHours(),10);
  }
  const fallback=engine.plan([{...print,deadline:monday+45*M}],hours,monday,null,
    {estimates:{print:{mu:30,sigma:0,avoid_contention:[{weekday:0,hour_bucket:9}]}}});
  assert.equal(fallback.assignments[0].start,monday);
});
test('Audit P0-1 rejects the 15 minute overlap against a failed retained appointment', () => {
  const engine=context.ScheduleCore;
  const tasks=[task('A',{duration:45,deadline:time(9,55)}),task('B',{start:time(9,30),duration:30,deadline:time(10)})];
  const snapshot=JSON.stringify(tasks), settings={start:'09:00',end:'17:00',breakMinutes:0};
  const result=engine.plan(tasks,settings,time(9));
  assert.equal(result.assignments[0].end-time(9,30),15*M);
  assert.equal(result.failures[0].id,'B');
  assert.throws(()=>engine.validateAssignments(tasks,result.assignments),/「A」与「B」/);
  assert.equal(JSON.stringify(tasks),snapshot);
  engine.validateAssignments([tasks[0],{...tasks[1],start:null}],result.assignments);
});
test('Audit P1-1 keeps ordinary work out of lunch, dinner and sleep boundaries', () => {
  const engine=context.ScheduleCore;
  const ranges=[[time(11,30),time(13)],[time(17,30),time(19)],[time(7),time(7,30)]];
  for(const [begin,expected] of ranges){
    const tasks=[task('ordinary')], result=engine.plan(tasks,{start:'06:00',end:'23:50',breakMinutes:0},begin);
    assert.equal(result.assignments[0].start,expected);
    assert.throws(()=>engine.validateAssignments(tasks,[{id:'ordinary',start:begin,end:begin+30*M}]),/休息边界/);
  }
});
test('Blank flex location stays in place even after 21:00',()=>{
  const engine=context.ScheduleCore, local=task('local',{title:'打印',location:'',outdoor:true,needs_travel:true});
  const late=time(21,15);
  const hours={start:'08:00',end:'22:45',breakMinutes:0};
  assert(!engine.errand(local));
  assert.equal(engine.plan([local],hours,late).assignments[0].start,late);
  const course=task('water',{kind:'fixed',focus_level:'water',location:'教室',start:time(14),end:time(15)});
  const slot={id:'local',start:time(14,10),end:time(14,40)};
  engine.validateAssignments([{...local,water_friendly:true},course],[slot],true);
  assert.throws(()=>engine.validateAssignments([local,course],[slot],true),/重叠/);
});
console.log(`Completed ${count} scheduling checks.`);
