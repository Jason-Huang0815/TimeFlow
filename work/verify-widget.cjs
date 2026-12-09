const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const src = path.join(__dirname, 'android-src');
const page = fs.readFileSync(path.join(src, 'assets/index.html'), 'utf8');
const begin = page.indexOf('function widgetHTML()');
const end = page.indexOf("document.addEventListener(", begin);
const render = new vm.Script(page.slice(begin,end) + ';widgetHTML()');
for(const mode of ['water','normal','due','idle']){
  const completeId = ['water','normal'].includes(mode) ? 'flex-1' : null;
  const model = {mode, title:'标题<', meta:'09:00–09:30 · 练习室', hint:'提示', footer:'待办 2 项',
    weather:'天气待更新', status:mode, urgent:mode==='normal', progress:completeId?35:-1,
    completeId, button:completeId?'完成':mode==='due'?'去结账':'打开顺时'};
  const markup=render.runInNewContext({cur:3, now:()=>0, native:{widgetPreview:()=>JSON.stringify(model)},
    h:value=>String(value).replaceAll('<','&lt;')});
  for(const text of ['标题&lt;',model.meta,model.hint,model.footer,model.weather,model.button])assert.ok(markup.includes(text));
  assert.equal(markup.includes('data-done="flex-1"'),Boolean(completeId));
  assert.equal(markup.includes('class="progress"'),Boolean(completeId));
  assert.equal(markup.includes('class="flag"'),model.urgent);
  assert.equal(markup.includes('data-widget-checkout'),mode==='due');
}
const layout=fs.readFileSync(path.join(src,'res/layout/next_widget.xml'),'utf8');
const binding=fs.readFileSync(path.join(src,'java/cn/shunshi/personal/TaskSystem.java'),'utf8');
for(const match of binding.matchAll(/R\.id\.(widget_\w+)/g))assert.ok(layout.includes('@+id/'+match[1]+'"'),match[1]);
assert.match(layout,/<ProgressBar[^>]*android:layout_height="3dp"/);
console.log('PASS four widget preview states, escaping, click targets and native resource mappings');
