const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const html = fs.readFileSync(path.join(__dirname,'android-src/assets/index.html'),'utf8');
// Parse the entire bundled program before driving the map click handler.
for(const script of html.matchAll(/<script[^>]*>([\s\S]*?)<\/script>/g))new vm.Script(script[1]);
const nodes = [
  {id:'a',name:'教学楼A座',lat:30,lon:110},
  {id:'b',name:'教学楼B座',lat:30.02,lon:110},
  {id:'c',name:'活动中心',lat:null,lon:null}
];
const graph = {nodes,edges:[{from:'a',to:'b',walk_min:10,ebike_min:5}],
  routes:[{from:'a',to:'b',walk_source:'amap',walk_m:1230,walk_min:17}]};
const context = {S:{campus_graph:graph},h:String,document:{addEventListener(type,fn){context.click=fn;}},
  ico:()=>'',openSheet(content){context.sheet=content;}};
vm.createContext(context);
const map = html.slice(html.indexOf('function graphDisplay('),html.indexOf('function requestReview('));
vm.runInContext(map,context);
const start=html.indexOf("document.addEventListener('click', async event => {");
const end=html.indexOf('\n});',start);
vm.runInContext(html.slice(start,end+4),context);
(async()=>{
  assert.match(context.campusMap(),/data-route-group="area:教学楼"/);
  await context.click({target:{closest:sel=>sel==='[data-route-group]'?{dataset:{routeGroup:'area:教学楼'}}:null}});
  assert.match(context.sheet,/data-route-node="a"/);
  await context.click({target:{closest:sel=>sel==='button'?{dataset:{routeNode:'a'}}:null}});
  assert.match(context.sheet,/从 教学楼A座 出发/);
  assert.match(context.sheet,/教学楼B座/);
  assert.match(context.sheet,/步行 · 高德实测 · 17 分钟 · 1.23 公里/);
  assert.match(context.sheet,/骑行 · 本地估算 · 5 分钟 · 距离未知/);
  assert.match(context.sheet,/活动中心[\s\S]*步行 · <button[^>]+data-find-poi="c"[^>]*>待确认位置/);
  assert.doesNotMatch(context.routeDetails(graph,'b'),/高德实测/);
  Object.assign(graph.routes[0],{ebike_source:'walk_est',ebike_min:6,ebike_m:1500});
  assert.match(context.routeDetails(graph,'a'),/由步行推算 · 6 分钟 · 1500 米/);
  nodes.push({id:'d',name:'资料中心',lat:30.03,lon:110});
  graph.edges.push({from:'a',to:'d',walk_min:10,ebike_min:5});
  graph.routes.push({from:'d',to:'a',walk_source:'amap',walk_m:1080,walk_min:12,ebike_source:'walk_est',ebike_m:1080,ebike_min:5},
    {from:'a',to:'d',walk_source:'amap_reverse',walk_m:1080,walk_min:12,ebike_source:'walk_est_reverse',ebike_m:1080,ebike_min:5});
  assert.match(context.campusMap(),/<line /); assert.doesNotMatch(context.campusMap(),/步\d+m|通勤/);
  assert.match(context.routeDetails(graph,'a'),/复用反向高德路线 · 12 分钟/);
  assert.match(context.campusMap(),/重查全部路线/);
  console.log('PASS grouped SVG click, building choice, every destination, directional distance and independent sources');
})().catch(error=>{console.error(error);process.exitCode=1;});
