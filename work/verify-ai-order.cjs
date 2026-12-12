const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
const html=fs.readFileSync('work/android-src/assets/index.html','utf8');
const context={Date,Intl,Map,Set,Number,Math,Infinity,TextEncoder};vm.createContext(context);
for(const id of ['scheduler-core','ai-order-core'])vm.runInContext(html.match(new RegExp(`<script id="${id}">([\\s\\S]*?)<\\/script>`))[1],context);
const C=context.ScheduleCore,A=context.AiSchedule,M=60000,now=new Date(2026,9,25,9,12).getTime(),prefs={start:'09:00',end:'21:00',breakMinutes:10};
const task=(id,extra={})=>({id,title:id,duration:30,priority:2,deadline:null,start:null,done:false,kind:'flex',createdAt:0,...extra});
const fixed=task('fixed',{title:'PRIVATE FIXED TITLE',kind:'fixed',start:now+60*M}),active=task('active',{start:now-5*M}),done=task('done',{done:true}),one=task('one'),two=task('two');
const tasks=[fixed,active,done,one,two],payload=A.payload(tasks,prefs,now,'先做短任务');
assert.equal(payload.tasks.map(t=>t.id).join(','),'one,two');
assert(!JSON.stringify(payload).includes('PRIVATE FIXED TITLE'));assert(!JSON.stringify(payload).includes('completedAt'));assert.equal(payload.busy.length,2);
const snapshot=JSON.stringify(tasks);
const valid=A.validate(tasks,now,{order:['two','one'],reasons:{two:'<img src=x onerror=alert(1)>'},advice:'先做two'});
const plan=C.plan(tasks,prefs,now,valid.order);
assert.equal(plan.assignments.map(t=>t.id).join(','),'two,one');assert.equal(JSON.stringify(tasks),snapshot);
assert(plan.kept.includes('fixed')&&plan.kept.includes('active'));
for(const a of plan.assignments){const t=tasks.find(t=>t.id===a.id);assert(a.start>=now);assert(a.start+t.duration*M+10*M<=fixed.start||a.start>=C.endOf(fixed)+10*M);assert(a.start>=C.endOf(active)+10*M);}
for(const order of [['one'],['one','one'],['one','fake'],['fixed','one'],[5,'two'],null])assert.throws(()=>A.validate(tasks,now,{order}));
const urgent=task('urgent',{deadline:now+M});const impossible=C.plan([urgent,one],prefs,now,['one','urgent']);assert(impossible.failures.some(t=>t.id==='urgent'));
assert.throws(()=>A.payload([fixed,done],prefs,now,''));assert.throws(()=>A.payload(Array.from({length:31},(_,i)=>task('t'+i)),prefs,now,''));
const copied=A.validate(tasks,now,{order:['one','two'],reasons:{one:'x'.repeat(1000)},advice:'z'.repeat(3000)});assert.equal(copied.reasons.one.length,200);assert.equal(copied.advice.length,800);
const sensitive=task('sensitive',{completedAt:123,privateNote:'DO NOT UPLOAD',otherSecret:'NO'});assert(!JSON.stringify(A.payload([sensitive],prefs,now,'')).includes('DO NOT UPLOAD'));
const pendingCheckout=task('overdue',{start:now-60*M,checkout_type:null,actual_duration_min:null});
const review=task('review',{start:now+120*M,review_kind:'mistakes'});
const safe=A.payload([pendingCheckout,review,one],prefs,now,'');
assert.equal(safe.tasks.map(t=>t.id).join(','),'review,one');
assert.equal(safe.busy.length,0);
assert(!JSON.stringify(safe).includes('actual_duration_min'));
const cancelled=task('cancelled',{cancelled:true,start:now+30*M});
const started=task('started',{started_at:now,start:now+180*M});
const late=task('late',{deadline:now+96*60*M,priority:3,start:now+50*M});
const due=task('due',{deadline:now+48*60*M,priority:1});
const sooner=task('sooner',{deadline:now+90*M,priority:1});
const highNew=task('high-new',{priority:3,createdAt:2});
const highOld=task('high-old',{priority:3,createdAt:1});
const low=task('low',{priority:1,createdAt:0});
const pool=[fixed,active,started,pendingCheckout,cancelled,late,due,sooner,low,highNew,highOld];
const expected=['sooner','due','late','high-old','high-new','low'].join(',');
const wrong=['low','high-new','high-old','late','due','sooner'];
const ordered=A.payload(pool,prefs,now,'');
assert.equal(ordered.tasks.map(t=>t.id).join(','),expected);
assert.equal(ordered.tasks.find(t=>t.id==='high-old').created_at,1);
assert.equal(A.validate(pool,now,{order:wrong}).order.join(','),expected);
const vacancy=C.batchPlan([late,due,highOld],prefs,now,['high-old','late','due'],{});
assert.equal(vacancy.assignments.map(t=>t.id).join(','),'due,late,high-old');
assert(vacancy.assignments[0].start<vacancy.assignments[1].start);
assert(C.batchPlan(pool,prefs,now,wrong,{}).kept.includes('started'));
const departure=new Date(2026,9,25,15,40).getTime();
const prior=task('prior',{kind:'fixed',location:'综合教学楼301',start:departure-60*M,duration:60,done:true});
const dorm=task('dorm',{location:'南区公寓3栋',duration:20});
const ride={graph:{nodes:[{id:'a',name:'综合教学楼'},{id:'b',name:'南区公寓3栋'}],
  routes:[{from:'a',to:'b',walk_min:25,ebike_min:15}]},now:departure,breakMinutes:10};
assert.equal(C.batchPlan([prior,dorm],prefs,departure,null,{travel:ride}).assignments[0].start,departure+15*M);
ride.weather={updated_at:departure,mode:'rain_walk'};
const wet=C.batchPlan([prior,dorm],prefs,departure,null,{travel:ride}).assignments[0];
assert.equal(wet.start,departure+25*M);
C.validateAssignments([prior,dorm],[wet],false,ride);
assert.throws(()=>C.validateAssignments([prior,dorm],[{...wet,start:departure,end:departure+20*M}],false,ride),/通勤/);
vm.runInContext(html.match(/<script id="timeline-core">([\s\S]*?)<\/script>/)[1],context);
const T=context.TimelineRules,tctx={START:450,END:1380,earliest:780,hard:[{s:870,e:935}],water:[{s:960,e:1010}],meals:[{s:1050,e:1140}]};
const long={dur:45,water:false},short={dur:15,water:true};
const swapped=T.canSwap(tctx,{item:long,s:810},{item:short,s:855},[]);
assert(swapped.ok&&swapped.sa===825&&swapped.sb===810,'Adjacent 45 + 15 is packed into the same interval after swapping');
assert(!T.canSwap({...tctx,hard:[{s:825,e:900}]},{item:long,s:810},{item:short,s:855},[]).ok,'Invalid swap does not mutate original placement');
assert(T.checkPlacement(tctx,975,short,[]).inWater&&!T.checkPlacement(tctx,1000,short,[]).ok);
assert(T.checkPlacement(tctx,1050,short,[]).ok&&!T.checkPlacement(tctx,775,short,[]).ok);
assert(T.checkPlacement({...tctx,END:1440},1400,short,[]).ok);
assert(!T.checkPlacement({...tctx,END:1440},1430,short,[]).ok);
assert.equal(T.findFirstSlot(tctx,short,[],781),785);
console.log('PASS strict four-layer AI/local ordering, moved reservations, checkout/fixed locks and minimal payload');

const date=new Date(2026,11,4,13,0).getTime(), dueStamp=date+24*60*M;
const candidate=task('duplicate',{title:'人工智能作业',deadline:dueStamp});
const proposal={kind:'flex',title:'提交人工智能大作业',deadline:dueStamp+48*60*M};
assert.equal(C.matchingTodo([candidate],proposal)?.id,'duplicate');
assert.equal(C.matchingTodo([candidate],{...proposal,deadline:proposal.deadline+1}),null);
assert.equal(C.matchingTodo([candidate],{...proposal,deadline:null}),null);
assert.equal(C.matchingTodo([{...candidate,deadline:null}],{...proposal,deadline:null})?.id,'duplicate');
assert.equal(C.matchingTodo([{...candidate,kind:'fixed'},{...candidate,done:true},{...candidate,cancelled:true}],proposal),null);
vm.runInContext(html.match(/<script id="weekly-insights-core">([\s\S]*?)<\/script>/)[1],context);
const W=context.WeeklyInsights;
const report=state=>W.buildWeeklyInsights(W.stateSnapshot(state,date));
const boundary={...tctx,earliest:450,hard:[{id:'class',s:540,e:600}],water:[],quote:()=>8};
assert.match(T.checkPlacement(boundary,600,{id:'lab',dur:20},[]).reason,/8 分钟，最早 10:08/);
assert(T.checkPlacement(boundary,608,{id:'lab',dur:20},[]).ok);
const cleared=report({weekly_archive:{week:'2026-11-30',counts:{4:1},recent:[{budget:60,actual:55,at:date,title:'OS 作业'}]},
  tasks:[task('rest',{done:true,protected_from:date-30*M,protected_until:date})]});
assert.equal(cleared.metrics.done,1);assert.equal(cleared.days[4].count,1);assert.equal(cleared.comparisons[0].actual,55);
assert.equal(cleared.split.find(x=>x.key==='protected').min,30);assert(cleared.split.find(x=>x.key==='free').min>0);
assert.equal(C.matchingTodo([task('a',{title:'计组作业 1'})],{kind:'flex',title:'计组作业 2'}),null);
assert.equal(C.matchingTodo([task('a',{title:'OS 作业'})],{kind:'flex',title:'操作系统作业'})?.id,'a');
const empty=report({});
assert(empty.ml.cold&&empty.energy.prior&&empty.metrics.done===0&&empty.days.length===7&&empty.energy.pts.length===17);
const classStart=new Date(2026,11,4,10).getTime(), finish=classStart+20*M;
const rich=report({tasks:[
  task('water-class',{kind:'fixed',start:classStart,end:classStart+90*M,focus_level:'water'}),
  task('within',{done:true,start:classStart,end:classStart+30*M,completedAt:finish,is_early_done:true,water_friendly:true,actual_duration_min:20}),
  task('cancelled',{done:true,completedAt:finish,cancelled:true}),
  task('interrupted',{done:true,completedAt:finish,checkout_type:'emergency_paused'})
],ml_state:{sample_count:25,effective_samples:25,energy_curve:{5:9},manual_slot_prefs:[4,0,-3,6],
  timed_base_msre:.09,timed_model_msre:.04},monthly_stats:[{fixed:8,flex:4}],
  contention_logs:[{topic_tag:'打印',hour_bucket:10,ts:date},{topic_tag:'打印',hour_bucket:10,ts:date-7*1440*M}],
  campus_graph:{edges:[{samples:1,peak_factor:1.25}]}});
assert(!rich.ml.cold&&!rich.energy.prior&&rich.metrics.done===1&&rich.metrics.earlyMin===10&&rich.metrics.water===1);
assert.equal(rich.split.find(row=>row.key==='fixed').min,90);
assert.equal(rich.split.find(row=>row.key==='study').min,0);
assert.equal(rich.ml.error.initial,30);
assert.equal(rich.ml.error.now,20);
assert.equal(rich.ml.archived,12);
assert(rich.ml.tags.prefs.length===3&&rich.ml.tags.contention.length===1&&rich.ml.tags.peak.length===1);
assert(!/NaN|undefined/.test(JSON.stringify(rich)+JSON.stringify(empty)));
console.log('PASS AI duplicate boundaries and real weekly insights, including empty/cold and trained/archived state');
