import cn.shunshi.personal.TaskRules;
import cn.shunshi.personal.StateV2;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;

public class TaskRulesTest {
    static TaskRules.Task task(String id,long start,int duration,boolean done){TaskRules.Task t=new TaskRules.Task();t.id=id;t.title=id;t.start=start;t.duration=duration;t.priority=2;t.done=done;return t;}
    static void check(boolean result,String message){if(!result)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        long now=1792890720000L, minute=TaskRules.MINUTE;
        TaskRules.Task active=task("active",now-10*minute,30,false),future=task("future",now+10*minute,30,false),expired=task("expired",now-60*minute,30,false),done=task("done",now,30,true),unscheduled=task("unscheduled",0,30,false);
        check(TaskRules.next(Arrays.asList(future,active,expired,done,unscheduled),now)==active,"Current task must precede future task");
        check(TaskRules.next(Arrays.asList(expired,done,unscheduled),now)==null,"No next task if only done, expired or unscheduled");
        check(TaskRules.next(Collections.emptyList(),now)==null,"Empty is valid");
        check(!TaskRules.reminderDue(future,now),"Do not remind 10 minutes early");
        check(TaskRules.reminderDue(future,now+5*minute),"Remind five minutes early");
        check(!TaskRules.reminderDue(future,now+20*minute),"Never remind after start");
        check(!TaskRules.reminderDue(future,now+25*minute),"Do not send stale reminders");
        check(!TaskRules.reminderDue(done,now),"Do not remind completed task");
        check(!TaskRules.reminderDue(expired,now),"Do not remind ended task");
        check(!TaskRules.reminderDue(unscheduled,now),"Do not remind unscheduled task");
        String oldKey=future.reminderKey();future.start+=minute;check(!oldKey.equals(future.reminderKey()),"Rescheduled task needs a distinct reminder key");
        check(TaskRules.next(Arrays.asList(active,future),active.end())==future,"Task ending exactly now is no longer current");
        TaskRules.Task water=task("water",now-20*minute,45,false);
        water.kind="fixed";water.water=true;active.kind="flex";
        check(TaskRules.next(Arrays.asList(water,active,future),now)==active,"Simultaneous water-course work takes the widget focus");
        TaskRules.Widget sync=TaskRules.widget(Arrays.asList(water,active,future),now,"宜骑行");
        check("water".equals(sync.mode)&&sync.hint.contains(water.title)&&active.id.equals(sync.completeId)&&sync.progress==33,"Water host stays visible and only flex is completed");
        check("normal".equals(TaskRules.widget(Arrays.asList(active),now,"").mode),"Normal active widget");
        expired.kind="flex";
        TaskRules.Widget due=TaskRules.widget(Arrays.asList(expired),now,"");
        check("due".equals(due.mode)&&due.completeId==null&&due.progress<0&&"去结账".equals(due.button),"Due opens checkout");
        TaskRules.Widget idle=TaskRules.widget(Collections.emptyList(),now,"");
        check("idle".equals(idle.mode)&&idle.progress<0&&idle.footer.endsWith("0 项"),"Empty widget");
        check(TaskRules.widget(Arrays.asList(water),now,"").completeId==null,"No completion action for a fixed lesson");
        water.water=false;
        check(TaskRules.next(Arrays.asList(water,active,future),now)==water,"An ordinary fixed course keeps its usual ordering");
        active.cancelled=true;water.water=true;
        check(TaskRules.next(Arrays.asList(water,active,future),now)==water,"Cancelled work must not displace the water course");
        taskChains(now);
        stateContract(now);
        System.out.println("PASS water-course widget priority, reminder boundaries, v1 migration, lab chaining and consent median");
    }
    static void taskChains(long now) {
        TaskRules.Task lab=task("lab",now-20*TaskRules.MINUTE,5,false), report=task("report",now,45,false);
        lab.chainId=report.chainId="physics";lab.chainStep=2;lab.chainState="scheduled";report.chainStep=3;report.chainState="locked";
        lab.end=now+TaskRules.MINUTE;
        TaskRules.Task other=task("other",now,45,false);
        other.chainId="chemistry";other.chainStep=3;other.chainState="locked";
        check(TaskRules.next(Arrays.asList(report,other),now)==null,"Locked tasks must never be selected");
        check(!TaskRules.reminderDue(report,now),"Locked tasks must never remind");
        check(!TaskRules.updateChains(Arrays.asList(lab,report,other),now),"Explicit later end prevents premature unlock");
        check(TaskRules.updateChains(Arrays.asList(lab,report,other),lab.end()),"Exact end releases the report");
        check(report.chainState.equals("ready")&&other.locked(),"Only reports within the same chain are released");
        check(!TaskRules.updateChains(Arrays.asList(lab,report,other),lab.end()),"Repeated refresh does not alter state");
        report.chainState="locked";lab.done=true;
        check(TaskRules.updateChains(Arrays.asList(lab,report),now)&&report.chainState.equals("ready")&&lab.chainState.equals("done"),"Manual completion releases reports immediately");
        lab.location=" B302 ";lab.starter="准备讲义";lab.note="旧备注";
        check(lab.details().equals("B302 · 🔥 2分钟启动 · 准备讲义"),"Widget details prefer location and starter");
        lab.starter="";
        check(lab.details().equals("B302 · 旧备注"),"Legacy note fallback");
    }
    static void stateContract(long now)throws Exception {
        JSONObject oldTask=new JSONObject().put("id","old").put("title","旧日程").put("kind","fixed").put("start",now)
            .put("duration",50).put("priority",2).put("done",true).put("note","保留备注").put("repeatId","series")
            .put("repeatLabel","每周").put("completedAt",now).put("custom","kept");
        JSONObject raw=new JSONObject().put("version",1).put("prefs",new JSONObject().put("start","08:00").put("end","22:00").put("breakMinutes",15))
            .put("tasks",new JSONArray().put(oldTask).put(new JSONObject().put("id","flex").put("title","待安排")
                .put("kind","flex").put("start",JSONObject.NULL).put("duration",30).put("priority",1).put("done",false)))
            .put("moodLogs",new JSONArray().put("legacy"));
        JSONObject migrated=StateV2.migrate(raw.toString());
        JSONObject first=migrated.getJSONArray("tasks").getJSONObject(0);
        check(migrated.getInt("version")==3&&migrated.getJSONObject("meta").getInt("version")==3,"Initialize top-level and metadata versions");
        check(migrated.getJSONObject("meta").getInt("leave_cards")==2&&migrated.getJSONObject("meta").getString("mode").equals("normal"),"Metadata defaults");
        check(migrated.getJSONArray("tasks").length()==2&&migrated.getJSONArray("moodLogs").length()==1,"Preserve legacy tasks and optional collections");
        check(first.getLong("end")==now+50*TaskRules.MINUTE&&first.getBoolean("done")&&first.getLong("completedAt")==now,"Migrate explicit end and preserve completion");
        check(first.getString("repeatId").equals("series")&&first.getString("repeatLabel").equals("每周")&&first.getString("note").equals("保留备注")&&first.getString("custom").equals("kept"),"Preserve repeated task identity, note and extensions");
        check(first.getInt("chain_step")==0&&first.isNull("focus_level")&&migrated.getJSONArray("tasks").getJSONObject(1).isNull("end"),"Optional defaults and unscheduled task");
        check(StateV2.migrate(migrated.toString()).toString().equals(migrated.toString()),"Migration is idempotent");
        JSONArray manyTasks = new JSONArray();
        String longNote = String.join("", Collections.nCopies(1000, "字"));
        for (int i = 0; i < 1250; i++) {
            manyTasks.put(new JSONObject().put("id", "legacy-" + i).put("title", "旧日程").put("kind", "flex")
                .put("start", JSONObject.NULL).put("duration", 50).put("priority", 2).put("done", false).put("note", longNote));
        }
        String largeOld = new JSONObject().put("version", 1).put("tasks", manyTasks).toString();
        String largeNew = StateV2.migrate(largeOld).toString();
        check(largeOld.length() < 1500000 && largeNew.length() > 1500000
            && StateV2.migrate(largeNew).getJSONArray("tasks").length() == 1250, "Expanded state from a valid large v1 backup remains readable");
        for(String key:new String[]{"chains","slang_dict","emergency_logs","shop_items","quotes","event_log"}) check(migrated.optJSONArray(key)!=null,"Missing collection: "+key);
        ZoneId zone=ZoneId.of("Asia/Shanghai");
        long start=java.time.LocalDate.of(2026,12,2).atTime(14,0).atZone(zone).toInstant().toEpochMilli();
        long end=start+150*TaskRules.MINUTE;
        JSONArray tasks=new JSONArray();
        for(int i=0;i<4;i++){
            int step=Math.min(i+1,3);
            JSONObject task=new JSONObject().put("id","legacy-"+i).put("title","示例历史任务").put("duration",i==1?150:45)
                .put("kind",i==1?"fixed":"flex").put("done",false).put("priority",2)
                .put("chain_id","legacy-chain").put("chain_step",step).put("chain_state",i==0?"ready":i==1?"scheduled":"locked");
            if(i==1)task.put("start",start).put("end",end).put("location","B302");
            tasks.put(task);
        }
        JSONArray steps=new JSONArray().put(new JSONObject().put("step",1).put("state","ready"))
            .put(new JSONObject().put("step",2).put("state","scheduled")).put(new JSONObject().put("step",3).put("state","locked"));
        JSONObject chain=new JSONObject().put("id","legacy-chain").put("steps",steps);
        JSONObject withLab=StateV2.migrate(new JSONObject().put("version",2).put("tasks",tasks)
            .put("chains",new JSONArray().put(chain)).toString());
        check(StateV2.updateChains(withLab,end),"End boundary unlock persists to JSON");
        check(withLab.getJSONArray("tasks").getJSONObject(3).getString("chain_state").equals("ready")
            &&withLab.getJSONArray("chains").getJSONObject(0).getJSONArray("steps").getJSONObject(2).getString("state").equals("ready"),"Readiness is synchronized across task and chain summaries");
        for (int hour : new int[]{22,8,20,21}) {
            StateV2.recordConsent(migrated,hour!=8,java.time.LocalDate.of(2026,12,1).atTime(hour,0).atZone(zone).toInstant().toEpochMilli(),zone);
        }
        check("21:00–21:30".equals(migrated.getJSONObject("capsules").getString("auto_window"))
            &&migrated.getJSONObject("capsules").getJSONArray("consent_logs").length()==4,"Median uses three accepted local minutes and records decline");
    }
}
