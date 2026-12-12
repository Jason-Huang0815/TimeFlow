package cn.shunshi.personal;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public class CompetitionTest {
    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }

    // Exercise the production preference transaction without a device. Edits become visible only at commit.
    private static SharedPreferences preferences(Map<String,String> values) {
        return (SharedPreferences)Proxy.newProxyInstance(CompetitionTest.class.getClassLoader(),
            new Class<?>[]{SharedPreferences.class}, (proxy,method,args)->{
                switch(method.getName()){
                    case "contains": return values.containsKey(args[0]);
                    case "getString": return values.getOrDefault(args[0],(String)args[1]);
                    case "edit":
                        Map<String,String> pending=new HashMap<>();
                        return Proxy.newProxyInstance(CompetitionTest.class.getClassLoader(),new Class<?>[]{SharedPreferences.Editor.class},
                            (editor,op,params)->{
                                switch(op.getName()){
                                    case "putString": pending.put((String)params[0],(String)params[1]); return editor;
                                    case "remove": pending.put((String)params[0],null); return editor;
                                    case "commit":
                                        pending.forEach((k,v)->{if(v==null)values.remove(k);else values.put(k,v);});
                                        return true;
                                    default: throw new AssertionError(op);
                                }
                            });
                    default: throw new AssertionError(method);
                }
            });
    }

    private static void duplicateChatActions()throws Exception{
        ZoneId zone=ZoneId.of("Asia/Shanghai");
        long now=Instant.parse("2026-12-03T01:00:00Z").toEpochMilli();
        JSONObject state=StateV2.migrate("{\"version\":3,\"tasks\":[]}");
        JSONObject original=new JSONObject().put("id","assignment").put("kind","flex").put("title","人工智能作业")
            .put("deadline",now+24*60*TaskRules.MINUTE).put("duration",35);
        state.getJSONArray("tasks").put(original);
        JSONObject params=new JSONObject().put("kind","flex").put("title","提交人工智能大作业").put("duration",25)
            .put("deadline","2026-12-05T09:00");
        check(ActionExecutor.matchingTodo(state,params,zone)==original,"Core title pairs match nearby deadlines");
        params.put("deadline","2026-12-08T09:00");
        check(ActionExecutor.matchingTodo(state,params,zone)==null,"Distant deadlines stay independent");
        params.put("deadline","2026-12-05T09:00");
        JSONObject action=new JSONObject().put("type","create_task").put("summary","新建待办").put("params",params);
        state.getJSONArray("chat_messages").put(new JSONObject().put("id","suggestion").put("role","ai")
            .put("actions",new JSONArray().put(action)));
        JSONObject input=new JSONObject().put("message_id","suggestion").put("selected",new JSONArray().put(0));
        String before=state.toString();
        try{Store.applyChatActions(state,input,now,zone);throw new AssertionError("Unconfirmed duplicate was created");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("相似")||expected.getMessage().contains("重复"),"Duplicate needs explicit decision");}
        check(state.toString().equals(before),"Unconfirmed choice leaves state unchanged");
        for(String choice:new String[]{"extend","new"}){
            JSONObject trial=new JSONObject(before);
            input.put("duplicate_choices",new JSONObject().put("0",new JSONObject().put("task_id","assignment").put("choice",choice)));
            Store.applyChatActions(trial,input,now,zone);
            JSONArray rows=trial.getJSONArray("tasks");
            boolean extend="extend".equals(choice);
            check(rows.length()==(extend?1:2)&&rows.getJSONObject(0).getInt("duration")== (extend?60:35),
                "Confirmed choice adds time or explicitly creates a separate task");
        }
        System.out.println("PASS AI duplicate detection, atomic refusal, add time and explicit new task");
    }
    private static void releaseFour() throws Exception {
        long now=Instant.parse("2026-12-03T06:00:00Z").toEpochMilli();
        JSONObject state=agenda(new JSONArray()
            .put(scheduled("a","阅读","fixed",now,30).put("location","甲楼B座312"))
            .put(scheduled("b","习题","flex",now+3600000,30).put("location","乙楼 201")));
        CampusRules.grow(state);
        JSONObject graph=state.getJSONObject("campus_graph");
        String from=CampusRules.id("甲楼B座"),to=CampusRules.id("乙楼");
        CampusRules.saveRoute(graph,from,to,"ebike","bike",12,900);
        LocationRules.bind(state,"甲楼B座","丙楼B座");
        state=StateV2.migrate(TaskArchive.compactJson(state));
        graph=state.getJSONObject("campus_graph");
        String renamed=CampusRules.id("丙楼B座");
        check("丙楼B座 312".equals(state.getJSONArray("tasks").getJSONObject(0).getString("location")),"room preserved");
        check(CampusRules.routeRecord(graph,renamed,to).getInt("ebike_min")==12 &&
            CampusRules.routeRecord(graph,to,renamed).getInt("ebike_m")==900,"both routes preserved after rename and reload");
        java.util.List<TaskRules.Task> upcoming=StateV2.tasks(state);
        CampusRules.reminderTravel(state,upcoming,now,ZoneId.of("UTC"));
        check(upcoming.get(1).remindAt()==now+43*60000L,"dry weather reminder includes 12-minute route plus 5");
        check(state.getJSONArray("tasks").getJSONObject(1).optInt("commute_min")==0,"derived travel never overwrites explicit lead");
        for(String text:new String[]{"精力调到6分","切换到考试周","设07:25闹钟"}){
            JSONArray effects=ActionExecutor.apply(state,AiSkillRouter.localSuggestion(text).getJSONArray("actions"),now,ZoneId.of("UTC"));
            if(text.startsWith("设"))check(effects.getJSONObject(0).getInt("minute")==25,"local alarm");
        }
        check(state.getJSONObject("meta").getInt("energy")==6&&"exam".equals(state.getJSONObject("meta").getString("mode")),"local commands");
        check(AiSkillRouter.localSuggestion("精力调到6分然后安排作业")==null&&AiSkillRouter.localSuggestion("设25:10闹钟")==null,"ambiguous command falls through");
    }
    public static void main(String[] args) throws Exception {
        releaseFour();
        rescheduleOpenCourse();
        solveChatSchedules();
        inferWaterForChat();
        longMoveAndMemory();
        capsuleTopics();
        memoryAndCompletedTruth();
        predictionAndCorrectionLoop();
        pinnedAlternatives();
        runningFixedAndBackfill();
        actionReceiptsAndMap();
        capsuleBatchAndManualQuota();
        bookingTravel();
        timelineTransactions();
        duplicateChatActions();
        ZoneId zone=ZoneId.of("Asia/Shanghai");
        long now=Instant.parse("2026-12-02T05:00:00Z").toEpochMilli();
        Map<String,String> values=new HashMap<>();
        SharedPreferences p=preferences(values);
        String original=" { \"version\" : 1, \"tasks\" : [], \"custom\" : \"本机独有\\n原始空白\" } ";
        values.put("state",original);
        Store.switchDemo(p,true,now,zone);
        String snapshot=values.get("state");
        check(original.equals(values.get("real_state_backup"))&&!snapshot.contains("本机独有"),"Original bytes and sandbox isolation");
        JSONObject state=new JSONObject(snapshot), model=state.getJSONObject("ml_state");
        Store.validate(snapshot);
        check(model.getInt("sample_count")==25&&model.getDouble("effective_samples")==25,"25 full-weight samples");
        double initial=model.getDouble("timed_base_msre"), learned=model.getDouble("timed_model_msre");
        double expectedError=0;
        for(int i=0;i<25;i++){
            double actual=24+(i*7)%20, squared=Math.pow((35-actual)/actual,2);
            expectedError=i==0?squared:expectedError+.2*(squared-expectedError);
        }
        check(Math.abs(initial-expectedError)<1e-12&&Math.abs(learned-expectedError)<1e-12,
            "Rounded pre-update predictions match the baseline for these 25 synthetic timings");
        LocalMlEngine.refit(state,zone);
        check(model.getDouble("timed_base_msre")==initial&&model.getDouble("timed_model_msre")==learned,
            "Refit rebuilds paired weekly accuracy without duplicating samples");
        JSONObject urgency=LocalMlEngine.deadlineUrgencies(state,now,zone);
        check("critical".equals(urgency.getJSONObject("demo-report").getString("level")),"Live deadline");
        JSONObject estimate=LocalMlEngine.taskEstimates(state,now,zone).getJSONObject("demo-report");
        check(estimate.getDouble("max_duration")>estimate.getDouble("min_duration"),"Learned interval");
        JSONObject graph=state.getJSONObject("campus_graph");
        check(graph.getJSONArray("nodes").length()==4&&CampusRules.edge(graph.getJSONArray("edges"),CampusRules.id("南区公寓3栋"),
            CampusRules.id("致远教学楼A座")).getDouble("peak_factor")>=1.25,"Four nodes and visible peak route");
        JSONArray heat=ResourceContention.heat(state,TaskIntelligence.find(state.getJSONArray("tasks"),"id","demo-laundry"),zone);
        check(heat.length()==1&&heat.getJSONObject(0).getInt("hour_bucket")==21&&heat.getJSONObject(0).getInt("weekday")==7,"Sunday heat");
        JSONObject quota=state.getJSONArray("quota_goals").getJSONObject(0);
        check(quota.getInt("completed_count")==3&&quota.getInt("total_count")==10&&quota.getString("weekend_window").equals("00:00-24:00"),"Rolling goal");
        check(state.getJSONArray("chain_templates").getJSONObject(0).getJSONArray("items").length()==1,"Learned companion");
        check(state.getJSONArray("pending_confirmations").length()==1&&CampusRules.advice(state,now).contains("带伞"),"Alias and umbrella");
        p.edit().putString("state",state.put("quotes",new JSONArray().put("沙盒修改")).toString()).commit();
        long oldSession=Store.session();
        Store.switchDemo(p,true,now,zone);
        check(Store.session()==oldSession&&p.getString("state","").contains("沙盒修改"),"Repeated enable preserves backup and live demo");
        Store.switchDemo(p,false,now,zone);
        check(values.size()==1&&original.equals(values.get("state")),"Exact restore, including unknown fields and whitespace");
        Store.switchDemo(p,false,now,zone);
        check(!Store.updateSession(null,oldSession,s->{throw new AssertionError();}).isEmpty(),"Late job cannot write restored data");
        String large=original.replace("本机独有",new String(new char[480000]).replace('\0','x'));
        values.put("state",large);
        Store.switchDemo(p,true,now,zone);
        check(!values.containsKey("state")&&large.equals(values.get("real_state_backup")),"Backup and demo obey combined budget");
        Store.switchDemo(p,false,now,zone);
        check(large.equals(values.get("state"))&&values.size()==1,"Large backup lossless restore");
        System.out.println("PASS competition fixture, trained model, deadlines, topology, linked template, contention, atomic switch and storage budget");
    }
    private static void rescheduleOpenCourse()throws Exception{
        ZoneId zone=ZoneId.of("Asia/Shanghai");
        long now=Instant.parse("2026-12-03T02:55:00Z").toEpochMilli();
        long start=Instant.parse("2026-12-03T02:00:00Z").toEpochMilli();
        JSONObject course=new JSONObject().put("id","course").put("kind","fixed").put("title","C++面向对象")
            .put("start",start).put("end",start+100*60000).put("done",false).put("duration",100).put("priority",2);
        JSONObject state=StateV2.migrate(new JSONObject().put("version",3).put("tasks",new JSONArray().put(course)).toString());
        JSONObject request=new JSONObject().put("text","把今天这节课挪到晚上");
        AiSkillRouter.prepare(request,state,now,zone);
        JSONArray courses=request.getJSONArray("upcoming_schedule");
        check(courses.getJSONObject(0).getBoolean("adjustable"),"Already-started fixed course is adjustable in context");
        JSONObject change=new JSONObject().put("task_id","course").put("start","2026-12-03 18:30:00").put("end","2026-12-03T21:30:00");
        JSONObject reply=new JSONObject().put("reply","请确认调课").put("schedule_updates",new JSONArray().put(change));
        BailianHttp.cleanChat(reply,request.getJSONArray("open_todos"),courses);
        JSONArray actions=reply.getJSONArray("actions");
        check(actions.length()==1&&!reply.has("schedule_updates"),"Legacy fixed-course change reaches confirmation");
        state.getJSONArray("tasks").getJSONObject(0).put("cancelled",true);
        String before=state.toString();
        boolean rejected=false;
        try{ActionExecutor.apply(state,actions,now,zone);}catch(IllegalArgumentException expected){rejected=true;}
        check(rejected&&before.equals(state.toString()),"Cancelled course cannot be modified by stale confirmation");
        state.getJSONArray("tasks").getJSONObject(0).remove("cancelled");
        ActionExecutor.apply(state,actions,now,zone);
        Store.validate(TaskArchive.compactJson(state));
        JSONObject moved=state.getJSONArray("tasks").getJSONObject(0);
        check(moved.getLong("start")==Instant.parse("2026-12-03T10:30:00Z").toEpochMilli()
            &&moved.getLong("end")==Instant.parse("2026-12-03T13:30:00Z").toEpochMilli()
            &&moved.getInt("duration")==180&&"fixed".equals(moved.getString("kind")),"Fixed course can move to 18:30–21:30");
        System.out.println("PASS already-started fixed course reschedule, persisted-state validation and cancellation guard");
    }
    private static JSONObject scheduled(String id,String title,String kind,long start,int duration)throws Exception{
        return new JSONObject().put("id",id).put("title",title).put("kind",kind).put("start",start)
            .put("duration",duration).put("priority",2).put("done",false);
    }
    private static JSONObject proposedTask(String title,String start,String end,boolean water)throws Exception{
        JSONObject params=new JSONObject().put("title",title).put("kind","flex").put("start","2026-12-03T"+start)
            .put("end","2026-12-03T"+end).put("water_friendly",water);
        return new JSONObject().put("reply","请确认").put("actions",new JSONArray()
            .put(new JSONObject().put("summary",title).put("type","create_task").put("params",params)));
    }
    private static JSONObject agenda(JSONArray rows)throws Exception{
        return StateV2.migrate(new JSONObject().put("version",3).put("tasks",rows).toString());
    }
    private static JSONObject waterUpdate(String id,String start,String end)throws Exception{
        return new JSONObject().put("type","update_task").put("summary","调整时间").put("params",
            new JSONObject().put("task_id",id).put("start","2026-12-03T"+start).put("end","2026-12-03T"+end));
    }
    private static void inferWaterForChat()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T04:50:00Z").toEpochMilli(), course=now+70*60_000L;
        JSONObject state=agenda(new JSONArray()
            .put(scheduled("water","通识课","fixed",course,100).put("focus_level","water").put("water_friendly",false))
            .put(scheduled("hard","专业课","fixed",course+100*60_000L,100))
            .put(scheduled("speech","背诵free talk稿子","flex",0,20).put("water_friendly",false))
            .put(scheduled("lab","实验报告","flex",0,120).put("water_friendly",false)));
        JSONObject tail=proposedTask("实验报告续做","15:40","16:30",false).getJSONArray("actions").getJSONObject(0);
        tail.getJSONObject("params").remove("water_friendly");
        JSONArray raw=new JSONArray()
            .put(waterUpdate("speech","14:00","14:20")).put(waterUpdate("lab","14:20","15:30")).put(tail);
        JSONObject proposal=new JSONObject().put("reply","请确认").put("actions",new JSONArray(raw.toString()));
        ActionExecutor.preflight(state,proposal,"把背诵和实验报告安排在水课",now,zone);
        JSONArray actions=proposal.getJSONArray("actions");
        for(int i=0;i<2;i++){
            JSONObject params=actions.getJSONObject(i).getJSONObject("params");
            JSONObject original=raw.getJSONObject(i).getJSONObject("params");
            check(params.getBoolean("water_friendly")&&params.getString("start").equals(original.getString("start"))
                &&params.getString("end").equals(original.getString("end")),"Omitted water flag is filled and time is retained");
        }
        JSONObject tailParams=actions.getJSONObject(2).getJSONObject("params");
        check(!tailParams.has("water_friendly")&&tailParams.getString("start").equals("2026-12-03T19:00"),
            "Tail stays outside the class, with safe rest");
        JSONObject direct=new JSONObject(state.toString());
        ActionExecutor.apply(direct,new JSONArray().put(raw.getJSONObject(0)).put(raw.getJSONObject(1)),now,zone);
        check(direct.getJSONArray("tasks").getJSONObject(2).getBoolean("water_friendly")
            &&direct.getJSONArray("tasks").getJSONObject(3).getBoolean("water_friendly"),"Direct apply also infers water eligibility");
        JSONObject decline=waterUpdate("speech","14:00","14:20");
        decline.getJSONObject("params").put("water_friendly",false);
        JSONObject refused=new JSONObject().put("reply","请确认").put("actions",new JSONArray().put(decline));
        ActionExecutor.preflight(state,refused,"安排背诵",now,zone);
        JSONObject shifted=refused.getJSONArray("actions").getJSONObject(0).getJSONObject("params");
        check(!shifted.getBoolean("water_friendly")&&!shifted.getString("start").endsWith("14:00"),"Explicit false is respected");
        JSONObject create=proposedTask("课内速记","14:00","14:20",false).getJSONArray("actions").getJSONObject(0);
        create.getJSONObject("params").remove("water_friendly");
        JSONObject newTask=new JSONObject().put("reply","请确认").put("actions",new JSONArray().put(create));
        ActionExecutor.preflight(state,newTask,"安排课内速记",now,zone);
        check(create.getJSONObject("params").getBoolean("water_friendly"),"Creation infers water eligibility");
        ActionExecutor.apply(state,actions,now,zone);
        Store.validate(TaskArchive.compactJson(state));
        System.out.println("PASS missed water flags, two nonoverlapping water slots, corrected tail, explicit opt-out and atomic apply");
    }
    private static void solveChatSchedules()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T04:50:00Z").toEpochMilli();
        long one=now+10*60_000L, two=one+60*60_000L, waterEnd=two+100*60_000L;
        JSONObject agenda=agenda(new JSONArray().put(scheduled("lecture","看网课","flex",one,90)));
        JSONObject proposal=proposedTask("计组作业","13:00","14:30",false);
        String unchanged=agenda.toString();
        ActionExecutor.preflight(agenda,proposal,"优先安排计组作业",now,zone);
        JSONArray actions=proposal.getJSONArray("actions");
        check(actions.length()==2&&actions.getJSONObject(0).getJSONArray("requires").getInt(0)==1
            &&actions.getJSONObject(1).getJSONObject("params").getString("task_id").equals("lecture"),"Named priority receives linked move");
        check(unchanged.equals(agenda.toString()),"Preflight does not commit");
        ActionExecutor.apply(agenda,actions,now,zone);
        JSONArray rows=agenda.getJSONArray("tasks");
        check(rows.getJSONObject(1).getLong("start")==one&&rows.getJSONObject(0).getLong("start")>=one+105*60_000L,
            "Coursework keeps original slot, moved lecture starts after 15-minute break");
        JSONObject nonPriority=proposedTask("计组作业","13:00","14:30",false);
        ActionExecutor.preflight(agenda(new JSONArray().put(scheduled("lecture","看网课","flex",one,90))),
            nonPriority,"帮我看看今天",now,zone);
        check(nonPriority.getJSONArray("actions").length()==1,"Unrequested displacement is forbidden");
        JSONObject day=agenda(new JSONArray().put(scheduled("water","通识课","fixed",two,100).put("focus_level","water"))
            .put(scheduled("hard","专业课","fixed",waterEnd,100))
            .put(scheduled("rest","已完成任务","flex",one,30).put("done",true)
                .put("protected_from",one).put("protected_until",one+30*60_000L)));
        JSONObject context=new JSONObject().put("text","安排报告");
        AiSkillRouter.prepare(context,day,now,zone);
        JSONArray free=context.getJSONArray("free_slots");
        check(free.getJSONObject(0).getString("start").equals("2026-12-03T13:30"),"Protected time removed from free slots");
        check(free.getJSONObject(1).getBoolean("water_course")&&free.getJSONObject(1).getString("end").equals("2026-12-03T15:40"),
            "Water marked; adjacent professional course blocks availability");
        JSONObject report=proposedTask("实验报告续做","15:40","16:30",true);
        // Warm the identical fixture before measuring normal-case host latency.
        long speed=0;
        for(int i=0;i<48;i++){
            report=proposedTask("实验报告续做","15:40","16:30",true);
            long begin=System.nanoTime();
            ActionExecutor.preflight(day,report,"安排实验报告续做",now,zone);
            if(i>=16)speed+=System.nanoTime()-begin;
        }
        JSONArray corrected=report.getJSONArray("actions");
        check(corrected.getJSONObject(0).getString("summary").contains("休息")
            &&corrected.getJSONObject(0).getJSONObject("params").getString("start").equals("2026-12-03T19:00"),
            "Correction moves after professional class and meal, with rest");
        ActionExecutor.apply(day,corrected,now,zone);
        Store.validate(TaskArchive.compactJson(day));
        JSONObject waterAgenda=agenda(new JSONArray().put(scheduled("water","通识课","fixed",two,100).put("focus_level","water"))
            .put(scheduled("first","实验记录","flex",two,70).put("water_friendly",true)));
        JSONObject shortTask=proposedTask("整理资料","15:10","15:30",true);
        ActionExecutor.preflight(waterAgenda,shortTask,"整理资料",now,zone);
        check(shortTask.getJSONArray("actions").getJSONObject(0).getJSONObject("params").getString("start").endsWith("15:10"),
            "Two light tasks can touch in the same water course at exactly 90 cumulative minutes");
        JSONObject longTask=proposedTask("整理资料","15:10","15:40",true);
        ActionExecutor.preflight(waterAgenda,longTask,"整理资料",now,zone);
        check(longTask.getJSONArray("actions").getJSONObject(0).getJSONObject("params").getString("start").endsWith("15:55"),
            "Over 90 minutes and departure from water course require rest");
        JSONObject noBreak=proposedTask("连续学习","19:00","21:30",false);
        ActionExecutor.preflight(day,noBreak,"安排连续学习",now,zone);
        check(noBreak.has("actions"),"One long task may remain whole");
        System.out.printf(java.util.Locale.ROOT,"PASS chat priority, linked move, protected time, water and professional-course rest. Mean host preflight %.3f ms%n",speed/32_000_000d);
    }
    private static void memoryAndCompletedTruth()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T04:50:00Z").toEpochMilli();
        JSONObject state=agenda(new JSONArray()
            .put(scheduled("finished","抄写英语课稿子","flex",now-60*60000,20).put("completedAt",now-10*60000).put("done",true))
            .put(scheduled("cancelled","已取消练习","flex",now,10).put("completedAt",now).put("done",true).put("cancelled",true))
            .put(scheduled("first","练习一","fixed",now+60*60000,20).put("location","致远物理楼 212"))
            .put(scheduled("second","练习二","fixed",now+120*60000,20).put("location","致远物理楼 303"))
            .put(scheduled("third","练习三","fixed",now+180*60000,20).put("location","致远物理楼 201"))
            .put(scheduled("unclear","另一活动","fixed",now+240*60000,20).put("location","A404教室")));
        JSONArray oldNodes=state.getJSONObject("campus_graph").getJSONArray("nodes");
        oldNodes.put(new JSONObject().put("id","old-orphan").put("name","A404教室").put("freq",5));
        oldNodes.put(new JSONObject().put("id","old-room").put("name","致远物理楼 303").put("freq",3));
        state=StateV2.migrate(state.toString());
        check(state.getJSONObject("campus_graph").getJSONArray("nodes").length()==1
            &&LocationRules.uncertain("A404教室")&&LocationRules.uncertain("303"),"Same-building rooms merge including legacy nodes");
        JSONObject pending=TaskIntelligence.find(state.getJSONArray("pending_confirmations"),"source","A404教室");
        check(pending!=null&&pending.getString("target").isEmpty(),"Isolated room gets clarification without a guessed destination");
        LocationRules.bind(state,"物理实验","致远物理楼");
        state.getJSONArray("user_preferences").put("物理实验统一在已确认的实验楼");
        state.getJSONArray("slang_dict").put(new JSONObject().put("term","速记").put("meaning","用简短要点记录"));
        JSONObject chat=new JSONObject().put("action","chat").put("text","整理今天的状态");
        AiSkillRouter.prepare(chat,state,now,zone);
        JSONArray messages=BailianHttp.body("test-model",chat,false).getJSONArray("messages");
        String prompt=messages.getJSONObject(0).getString("content");
        check(prompt.length()<=2050&&prompt.contains("未知必问")&&prompt.contains("无需重复追问")&&prompt.contains("自然中文")&&prompt.contains("completed_today"),"Slim prompt preserves grounding, clarification and plain text");
        System.out.println("Wire system prompt chars: "+prompt.length());
        JSONObject facts=new JSONObject(messages.getJSONObject(messages.length()-1).getString("content"));
        check(facts.getJSONArray("completed_today").length()==1
            &&facts.getJSONArray("completed_today").getJSONObject(0).getString("id").equals("finished")
            &&facts.getJSONArray("completed_today").getJSONObject(0).getString("completed_at").endsWith("12:40")
            &&!facts.getJSONArray("open_todos").toString().contains("finished"),"Completed item appears only in today's completion facts");
        for(String action:new String[]{"chat","universal_image"}){
            JSONObject context=facts;
            if(!"chat".equals(action)){
                JSONObject image=new JSONObject().put("action",action).put("image_data_url","data:image/jpeg;base64,/9j/2Q==");
                AiSkillRouter.prepareImage(image,state);
                messages=BailianHttp.body("test-model",image,false).getJSONArray("messages");
                check(messages.getJSONObject(0).getString("content").contains("未知必问"),"Image shares the uncertainty rule");
                String content=messages.getJSONObject(messages.length()-1).getJSONArray("content").getJSONObject(0).getString("text");
                context=new JSONObject(content.substring(content.indexOf('{')));
            }
            check(context.getJSONArray("known_buildings").getString(0).equals("致远物理楼")
                &&context.getJSONObject("location_aliases").getString("物理实验").equals("致远物理楼")
                &&context.getJSONArray("user_preferences").length()==1&&context.getJSONArray("slang_dict").length()==1,
                "Confirmed memory arrives in "+action);
        }
        System.out.println("PASS map merge, isolated-room confirmation, shared model memory and completed-today source of truth");
    }
    private static JSONObject finalMessage(JSONObject payload)throws Exception{
        JSONArray messages=BailianHttp.body("test-model",payload,false).getJSONArray("messages");
        return new JSONObject(messages.getJSONObject(messages.length()-1).getString("content"));
    }
    private static void predictionAndCorrectionLoop()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T04:50:00Z").toEpochMilli();
        long mondayHour=Instant.parse("2026-11-30T05:10:00Z").toEpochMilli();
        long noon=now+10*60000, deadline=noon+8*3600000L, hour=3600000L;
        JSONObject exercise=scheduled("practice","练习记录","flex",0,30).put("deadline",deadline).put("priority",3);
        JSONObject lesson=scheduled("class","固定课程","fixed",noon+115*60000,20);
        JSONObject training=scheduled("train","计时样本","flex",now-160*60000,20).put("started_at",now-160*60000).put("energy_at_start",7);
        JSONArray initial=new JSONArray().put(exercise).put(lesson).put(training);
        for(int i=0;i<21;i++)initial.put(scheduled("done-"+i,"示例：已完成","flex",noon-hour,15)
            .put("done",true).put("completedAt",now-i*60000));
        initial.put(scheduled("future-done","时间尚未到达","flex",noon,15).put("done",true).put("completedAt",now+1));
        JSONObject state=agenda(initial);
        JSONArray tasks=state.getJSONArray("tasks");
        JSONObject model=state.getJSONObject("ml_state");
        model.put("effective_samples",39);
        model.getJSONObject("energy_curve").put("6",8.5);
        state.getJSONObject("capsules").put("topics",new JSONArray().put("新模型"));
        state.getJSONObject("prefs").put("breakMinutes",0);
        for(int i=0;i<3;i++)ResourceContention.record(state,exercise,mondayHour+i*24*hour,zone);
        JSONObject chat=new JSONObject().put("action","chat").put("text","夸夸我，再安排练习");
        JSONObject plan=new JSONObject().put("action","plan").put("tasks",new JSONArray().put(new JSONObject().put("id","practice")).put(new JSONObject().put("id","train")));
        AiSkillRouter.prepare(chat,state,now,zone);
        AiSkillRouter.preparePlan(plan,state,now,zone);
        JSONObject c=finalMessage(chat),p=finalMessage(plan);
        for(String key:new String[]{"energy_curve","prediction_at","timezone"})
            check(c.get(key).toString().equals(p.get(key).toString()),"Both final messages share "+key);
        JSONObject prior=TaskIntelligence.find(c.getJSONArray("local_priors"),"id","practice");
        JSONArray scoped=p.getJSONArray("local_priors");
        check(scoped.length()==1&&prior.similar(scoped.getJSONObject(0))
            &&TaskIntelligence.find(c.getJSONArray("local_priors"),"id","train")!=null
            &&!p.getJSONArray("local_priors").toString().contains("\"id\":\"train\""),"Plan sends the same prediction only for its actual candidate");
        check(prior.has("mu_min")&&prior.has("sigma_min")&&prior.has("risk")&&prior.getDouble("free_min")>0
            &&prior.getJSONArray("avoid_contention").length()==1,"Full prediction schema");
        check(c.getJSONArray("completed_today").length()==20&&c.getInt("completed_today_total")==21
            &&c.getBoolean("has_more")&&c.getJSONObject("milestones").getInt("completed_today")==21
            &&c.getJSONArray("capsule_topics").getString(0).equals("新模型")&&c.getInt("breakMinutes")==10,
            "Completion count, time window, effective break and topics arrive in the final message");
        JSONObject todo=TaskIntelligence.find(c.getJSONArray("open_todos"),"id","practice");
        check(!todo.getBoolean("started")&&todo.getInt("priority")==3
            &&TaskIntelligence.find(c.getJSONArray("open_todos"),"id","train").getBoolean("started"),"Accurate task state");
        TaskIntelligence.checkout(state,tasks.getJSONObject(2),"overtime","",now-112*60000,zone);
        AiSkillRouter.prepare(chat,state,now,zone);
        check(TaskIntelligence.find(finalMessage(chat).getJSONArray("local_priors"),"id","practice").getInt("mu_min")>prior.getInt("mu_min"),
            "A new checkout changes the next chat prediction");
        model.put("duration_weights",new JSONArray().put(.5)).put("residual_variance",.04);
        JSONObject action=waterUpdate("practice","13:15","13:45");
        JSONObject proposal=new JSONObject().put("reply","请确认").put("actions",new JSONArray().put(action));
        ActionExecutor.preflight(state,proposal,"安排练习记录",now,zone);
        JSONObject adjusted=proposal.getJSONArray("actions").getJSONObject(0).getJSONObject("params");
        check(adjusted.getString("start").endsWith("14:00")&&adjusted.getString("end").endsWith("14:51"),
            "Hot hour is skipped; learned 45 minutes plus six minutes before the hard class are reserved");
        JSONObject explicit=waterUpdate("practice","13:15","13:45");
        JSONObject exact=new JSONObject().put("reply","请确认").put("actions",new JSONArray().put(explicit));
        ActionExecutor.preflight(state,exact,"练习记录就放 13:15 到 13:45",now,zone);
        check(explicit.getJSONObject("params").getString("start").endsWith("13:15")
            &&explicit.getJSONObject("params").getString("end").endsWith("13:45"),"Explicit legal interval stays fixed even in a hot hour");
        ActionExecutor.apply(state,proposal.getJSONArray("actions"),now,zone);
        check(tasks!=state.getJSONArray("tasks")&&state.getJSONArray("tasks").getJSONObject(0).getInt("duration")==30,
            "Confirmed prediction reserves extra time without changing the nominal training baseline");
        TaskIntelligence.recordReviewDecline(state,"review-preview",now);
        TaskIntelligence.recordReviewDecline(state,"review-preview",now);
        JSONObject counts=TaskIntelligence.reviewFeedbackCounts(state);
        check(counts.getInt("batch_declined")==1,"Anonymous batch decline is deduplicated and summarized");
        JSONObject review=finalMessage(new JSONObject().put("action","review_split").put("goal","复习示例材料").put("feedback_counts",counts));
        check(review.getJSONObject("feedback_counts").getInt("batch_declined")==1&&!review.toString().contains("review-preview"),
            "Review request carries the consented anonymous aggregate only");
        System.out.println("PASS shared prediction wire payload, live sample learning, contention-aware correction and anonymous review feedback");
    }
    private static void pinnedAlternatives()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T00:50:00Z").toEpochMilli();
        JSONObject state=agenda(new JSONArray().put(scheduled("hard","专业课","fixed",now+70*60000,60)));
        JSONObject hard=proposedTask("准备练习","10:00","11:00",false);
        ActionExecutor.preflight(state,hard,"今天上午十点到十一点准备练习",now,zone);
        JSONObject alternative=hard.getJSONArray("actions").getJSONObject(0);
        check(!alternative.getBoolean("default_selected")&&alternative.getString("summary").contains("原定")
            &&alternative.getString("summary").contains("与硬课冲突")&&alternative.getString("summary").contains("备选改至")
            &&alternative.getJSONObject("params").getString("start").endsWith("13:00"),"Pinned hard conflict is explained and offered as opt-in only");
        check(state.getJSONArray("tasks").length()==1,"Preflight does not apply the alternative");
        ActionExecutor.apply(state,hard.getJSONArray("actions"),now,zone);
        check(state.getJSONArray("tasks").getJSONObject(1).getLong("start")==now+250*60000,"Opted-in alternative can apply");
        JSONObject learned=agenda(new JSONArray());
        learned.getJSONObject("ml_state").put("effective_samples",39).put("duration_weights",new JSONArray().put(.5));
        for(String request:new String[]{"上午七点到八点准备练习","七点到八点准备练习","明天晚上七点到八点准备练习"}){
            JSONObject guessed=proposedTask("准备练习","19:00","20:00",false);
            ActionExecutor.preflight(learned,guessed,request,now,zone);
            check(guessed.getJSONArray("actions").getJSONObject(0).getJSONObject("params").getString("end").endsWith("20:30"),
                "A different date or morning hour cannot pin a proposed evening interval");
        }
        JSONObject exact=proposedTask("准备练习","19:00","20:00",false);
        ActionExecutor.preflight(learned,exact,"今晚七点到八点准备练习",now,zone);
        check(exact.getJSONArray("actions").getJSONObject(0).getJSONObject("params").getString("end").endsWith("20:00"),
            "An explicit evening period applies to both endpoints");
        JSONObject rest=proposedTask("准备练习","11:45","12:45",false);
        ActionExecutor.preflight(learned,rest,"今天 11:45 到 12:45",now,zone);
        JSONObject recess=rest.getJSONArray("actions").getJSONObject(0);
        check(!recess.getBoolean("default_selected")&&recess.getString("summary").contains("休息红线"),"Explicit rest boundary produces an unselected alternative");
        JSONObject overdue=proposedTask("准备练习","19:00","20:00",false);
        overdue.getJSONArray("actions").getJSONObject(0).getJSONObject("params").put("deadline","2026-12-03T18:00");
        ActionExecutor.preflight(learned,overdue,"今晚七点到八点准备练习",now,zone);
        JSONObject beforeDeadline=overdue.getJSONArray("actions").getJSONObject(0);
        check(!beforeDeadline.getBoolean("default_selected")&&beforeDeadline.getString("summary").contains("超过截止时间"),"Deadline conflict requires explicit selection");
        System.out.println("PASS explicit clock and date matching, optional conflict alternatives, and alarm-free confirmation");
    }
    private static void runningFixedAndBackfill()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T13:00:00Z").toEpochMilli();
        JSONObject state=agenda(new JSONArray().put(scheduled("course","C++ 课","fixed",now+60*60000,60)));
        String original=state.toString();
        JSONObject move=waterUpdate("course","18:30","21:30");
        JSONObject proposal=new JSONObject().put("reply","请确认").put("actions",new JSONArray().put(move));
        ActionExecutor.preflight(state,proposal,"把 C++ 课改到今天 18:30–21:30",now,zone);
        JSONObject approved=proposal.getJSONArray("actions").getJSONObject(0);
        JSONObject params=approved.getJSONObject("params");
        check(approved.optBoolean("default_selected",true)&&"active".equals(approved.getString("same_day_fixed"))
            &&params.getString("start").endsWith("18:30")&&params.getString("end").endsWith("21:30"),
            "Explicit same-day update retains an already-started interval");
        try{
            ActionExecutor.apply(new JSONObject(original),proposal.getJSONArray("actions"),now+31*60000,zone);
            throw new AssertionError("Expired active card must not permit a historical write");
        }catch(IllegalArgumentException expected){
            check(expected.getMessage().contains("重新确认"),"Delayed approval explains why the card is stale");
        }
        ActionExecutor.apply(state,proposal.getJSONArray("actions"),now,zone);
        Store.validate(TaskArchive.compactJson(state));
        JSONObject persisted=StateV2.migrate(TaskArchive.compactJson(state)).getJSONArray("tasks").getJSONObject(0);
        check(persisted.getLong("start")==now-150*60000&&persisted.getLong("end")==now+30*60000
            &&!persisted.getBoolean("done")&&!persisted.has("same_day_fixed"),"Confirmed interval persists without transient authority metadata");
        JSONObject backfill=proposedTask("补记课程","14:00","15:00",false);
        backfill.getJSONArray("actions").getJSONObject(0).getJSONObject("params").put("kind","fixed");
        ActionExecutor.preflight(state,backfill,"补记今天 14:00 到 15:00 的固定课",now,zone);
        check("backfill".equals(backfill.getJSONArray("actions").getJSONObject(0).getString("same_day_fixed")),
            "Explicit backfill can record a same-day ended lesson");
        ActionExecutor.apply(state,backfill.getJSONArray("actions"),now,zone);
        StateV2.updateChains(state,now);
        check(state.getJSONArray("tasks").getJSONObject(1).getBoolean("done"),"Backfilled lesson can follow normal fixed completion");
        JSONObject impossible=proposedTask("另一门课程","14:00","15:00",false);
        impossible.getJSONArray("actions").getJSONObject(0).getJSONObject("params").put("kind","fixed").put("deadline","2026-12-03T15:00");
        ActionExecutor.preflight(state,impossible,"补记今天 14:00 到 15:00 的另一门固定课",now,zone);
        check(!impossible.has("actions")&&impossible.getString("operation_issue").contains("与硬课冲突")
            &&!impossible.getString("reply").contains("请确认"),"Conflicting historical lesson yields a specific reason without asking for confirmation");
        JSONObject ordinary=proposedTask("可调练习","18:30","21:30",false);
        ActionExecutor.preflight(agenda(new JSONArray()),ordinary,"今天 18:30 到 21:30 安排练习",now,zone);
        JSONObject optional=ordinary.getJSONArray("actions").getJSONObject(0);
        check(!optional.has("same_day_fixed")&&!optional.getJSONObject("params").getString("start").endsWith("18:30"),
            "Past-time allowance does not extend to flexible tasks");
        System.out.println("PASS same-day running fixed course, explicit backfill, expiry, collision and ordinary guards");
    }
    private static void actionReceiptsAndMap()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T05:00:00Z").toEpochMilli(),lesson=now+60*60000;
        String wing="致远教学楼B座", dorm="南区公寓3栋";
        JSONObject state=agenda(new JSONArray()
            .put(scheduled("dorm","整理物品","flex",lesson-24*60*60000,30).put("location",dorm).put("done",true))
            .put(scheduled("series-a","数据结构","fixed",lesson,60).put("location",wing+"312").put("repeatId","series")
                .put("water_friendly",true).put("focus_level","water"))
            .put(scheduled("series-b","数据结构","fixed",lesson+7*24*60*60000,60).put("location",wing+"301").put("repeatId","series"))
            .put(scheduled("series-done","数据结构","fixed",lesson-7*24*60*60000,60).put("location",wing+"311")
                .put("repeatId","series").put("done",true))
            .put(scheduled("series-cancelled","数据结构","fixed",lesson+8*24*60*60000,60).put("location",wing+"309")
                .put("repeatId","series").put("cancelled",true))
            .put(scheduled("work","背诵练习","flex",lesson+5*60000,25).put("water_friendly",true)));
        CampusRules.grow(state);
        JSONObject graph=state.getJSONObject("campus_graph");
        JSONObject link=CampusRules.edge(graph.getJSONArray("edges"),CampusRules.id(wing),CampusRules.id(dorm));
        check(graph.getJSONArray("nodes").length()==2&&TaskIntelligence.find(graph.getJSONArray("nodes"),"name",wing)!=null
            &&link!=null&&link.has("route_seeded")&&!link.getBoolean("route_seeded"),"Room suffixes collapse and the isolated wing links to the dorm");
        JSONObject payload=new JSONObject().put("text","整组课程换地点");
        AiSkillRouter.prepare(payload,state,now,zone);
        String longSummary=new String(new char[64]).replace('\0','改');
        JSONObject group=new JSONObject().put("type","update_task").put("summary",longSummary)
            .put("params",new JSONObject().put("repeat_id","series").put("location","综合实验楼303").put("note","走东侧入口"));
        JSONObject details=new JSONObject().put("type","update_task").put("summary","改任务属性")
            .put("params",new JSONObject().put("task_id","work").put("water_friendly",false));
        JSONObject notChosen=new JSONObject().put("type","set_energy").put("summary","未选中的动作")
            .put("params",new JSONObject().put("value",2));
        JSONObject reply=new JSONObject().put("reply","请确认").put("actions",new JSONArray().put(group).put(details).put(notChosen));
        BailianHttp.cleanChat(reply,payload.getJSONArray("open_todos"),payload.getJSONArray("upcoming_schedule"));
        ActionExecutor.preflight(state,reply,"整组换地点，更新任务属性",now,zone);
        check(reply.getJSONArray("actions").length()==3&&!reply.getJSONArray("actions").getJSONObject(0)
            .getJSONObject("params").has("start"),"The validity check does not try to move details-only updates");
        state.getJSONArray("chat_messages").put(reply.put("id","receipt").put("role","ai"));
        Store.applyChatActions(state,new JSONObject().put("message_id","receipt").put("selected",new JSONArray().put(1).put(0)),now,zone);
        state=StateV2.migrate(TaskArchive.compactJson(state));
        Store.validate(state.toString());
        JSONArray rows=state.getJSONArray("tasks");
        check(rows.getJSONObject(1).optLong("start")==lesson&&rows.getJSONObject(1).optString("location").equals("综合实验楼303")
            &&rows.getJSONObject(2).optString("location").equals("综合实验楼303")
            &&rows.getJSONObject(3).optString("location").equals(wing+"311")
            &&rows.getJSONObject(4).optString("location").equals(wing+"309")
            &&!rows.getJSONObject(5).optBoolean("water_friendly"),"Both metadata updates persist, excluding finished/cancelled series members");
        JSONObject receipt=state.getJSONArray("chat_messages").getJSONObject(0);
        JSONArray summaries=receipt.getJSONArray("actions_applied_summaries");
        check(receipt.getInt("actions_applied")==2&&!receipt.has("actions")&&summaries.length()==2
            &&summaries.getString(0).length()==60&&summaries.getString(1).equals("改任务属性"),
            "The saved acknowledgement contains only executed summaries, each within 60 characters");

        JSONObject alias=new JSONObject().put("type","save_location_alias").put("summary","记住标准楼栋")
            .put("params",new JSONObject().put("alias","综合实验楼").put("canonical","实验中心"));
        ActionExecutor.apply(state,new JSONArray().put(alias),now,zone);
        rows=state.getJSONArray("tasks");graph=state.getJSONObject("campus_graph");
        check(rows.getJSONObject(1).getString("location").equals("实验中心 303")
            &&rows.getJSONObject(2).getString("location").equals("实验中心 303")
            &&TaskIntelligence.find(graph.getJSONArray("nodes"),"name","实验中心")!=null,"Binding rewrites task locations and preserves room numbers");
        graph.put("lat",30.00).put("lon",110.00);
        JSONObject amap=new JSONObject().put("status","1").put("pois",new JSONArray()
            .put(new JSONObject().put("name","实验中心停车场").put("location","110.001,30.002"))
            .put(new JSONObject().put("name","实验中心楼").put("location","110.004,30.005"))
            .put(new JSONObject().put("name","实验中心").put("location","113,31")));
        JSONObject poi=LocationRules.selectPoi(amap,graph,"实验中心");
        check(poi.getString("name").equals("实验中心楼"),"POI prefers a nearby building, excluding parking and far-away namesakes");
        LocationRules.askPoi(state,"实验中心",poi);
        LocationRules.askPoi(state,"实验中心",poi);
        JSONObject card=state.getJSONArray("pending_confirmations").getJSONObject(0);
        check(state.getJSONArray("pending_confirmations").length()==1&&"poi".equals(card.getString("type"))
            &&card.isNull("status")&&TaskIntelligence.find(graph.getJSONArray("nodes"),"name","实验中心").isNull("lat"),
            "POI creates one pending card without committing unconfirmed coordinates");
        LocationRules.decide(state,card.getString("id"),true,"");
        JSONObject precise=TaskIntelligence.find(graph.getJSONArray("nodes"),"name","实验中心楼");
        check("confirmed".equals(card.getString("status"))&&precise.getDouble("lat")==30.005&&precise.getDouble("lon")==110.004
            &&precise.getBoolean("poi_confirmed")&&"实验中心楼".equals(state.getJSONObject("location_aliases").getString("实验中心"))
            &&rows.getJSONObject(1).getString("location").equals("实验中心楼 303")
            &&CampusRules.edge(graph.getJSONArray("edges"),CampusRules.id("实验中心楼"),CampusRules.id(dorm))!=null,
            "Confirmation binds the alias, locks coordinates, updates rooms and keeps a route ready for refresh");
        JSONObject place=new JSONObject().put("name","综合教学楼B座");
        JSONObject register=new JSONObject().put("type","add_campus_place").put("summary","登记楼栋").put("params",place);
        ActionExecutor.apply(state,new JSONArray().put(register),now,zone);
        LocationRules.askPoi(state,place.getString("name"),poi);
        JSONArray cards=state.getJSONArray("pending_confirmations");
        LocationRules.decide(state,cards.getJSONObject(cards.length()-1).getString("id"),false,"");
        check(LocationRules.hasPoiCard(state,place.getString("name")),"Prior ignored card exists");
        register.put("type","search_poi");place.put("keyword","教学楼东侧");
        ActionExecutor.apply(state,new JSONArray().put(register),now,zone);
        JSONObject persisted=StateV2.migrate(state.toString());
        JSONObject node=TaskIntelligence.find(persisted.getJSONObject("campus_graph").getJSONArray("nodes"),"name",place.getString("name"));
        check(!LocationRules.hasPoiCard(persisted,place.getString("name"))&&node.has("poi_request")&&node.getString("poi_keyword").equals("教学楼东侧"),"Map search generation survives reload and clears only this lock");
        verifyMapChoices();mapLifecycle();
        System.out.println("PASS chat action receipts, metadata-only changes, repeat series, room grouping, anchor routes and POI confirmation");
    }
    private static void verifyMapChoices()throws Exception{
        JSONObject state=StateV2.migrate("{\"version\":3,\"tasks\":[]}");
        JSONObject graph=state.getJSONObject("campus_graph");
        graph.put("lat",30).put("lon",110);
        String name="教学中心";
        JSONObject start=CampusRules.ensureNode(graph,name),dest=CampusRules.ensureNode(graph,"活动中心");
        JSONArray pois=new JSONArray();
        for(int i=3;i>=1;i--)pois.put(new JSONObject().put("id","p"+i).put("name",name).put("address","入口"+i).put("location","110.00"+i+",30"));
        pois.put(pois.get(1));
        JSONArray ranked=LocationRules.rankedPois(new JSONObject().put("pois",pois),graph,name);
        check(ranked.length()==3&&"p1".equals(ranked.getJSONObject(0).getString("poi_id")),"Rank nearest and deduplicate same ID");
        LocationRules.askPoi(state,name,ranked);
        JSONArray cards=state.getJSONArray("pending_confirmations");
        String id=cards.getJSONObject(0).getString("id");
        JSONObject action=new JSONObject().put("id",id).put("choice","next");
        for(int i=0;i<3;i++)LocationRules.poiChoice(state,action.put("index",i));
        LocationRules.poiChoice(state,action.put("index",3).put("choice","search").put("keyword","东侧教学中心"));
        check(!LocationRules.hasPoiCard(state,name)&&start.has("poi_request"),"Exhausted choices reopen search");
        LocationRules.askPoi(state,name,ranked);
        action.put("id",cards.getJSONObject(0).getString("id")).put("index",0).put("choice","next");
        LocationRules.poiChoice(state,action);
        String from=start.getString("id"),to=dest.getString("id");
        CampusRules.RouteLookup lookup=vehicle->{
            if(!"walking".equals(vehicle))throw new java.io.IOException();
            JSONObject path=new JSONObject().put("distance","732").put("cost",new JSONObject().put("duration","421"));
            return new JSONObject().put("route",new JSONObject().put("paths",new JSONArray().put(path)));
        };
        CampusRules.RouteSave save=(mode,vehicle,min,m)->CampusRules.saveRoute(graph,from,to,mode,vehicle,min,m);
        check(CampusRules.fetchRouteMode("walk",lookup,save)&&!CampusRules.fetchRouteMode("ebike",lookup,save),"Modes commit independently");
        JSONObject row=CampusRules.routeRecord(graph,from,to);
        JSONObject reverse=CampusRules.routeRecord(graph,to,from);
        check(row.getInt("walk_m")==732&&row.getInt("walk_min")==8&&"amap".equals(row.getString("walk_source"))&&!row.has("ebike_m")
            &&reverse.getInt("walk_min")==8&&"amap_reverse".equals(reverse.getString("walk_source")),"A walking measurement immediately covers both directions");
        CampusRules.saveRoute(graph,from,to,"walk","walking",18,1500);
        CampusRules.estimateRide(graph,from,to);
        check(row.getInt("ebike_min")==6&&row.getInt("ebike_m")==1500&&row.getString("ebike_source").equals("walk_est")
            &&reverse.getInt("ebike_min")==6&&reverse.getString("ebike_source").equals("walk_est_reverse"),"Walking-derived riding time also covers both directions");
        CampusRules.saveRoute(graph,to,from,"walk","walking",16,1470);
        CampusRules.saveRoute(graph,from,to,"walk","walking",19,1550);
        check(reverse.getInt("walk_min")==16&&row.getInt("walk_min")==19,"A separate measured reverse route remains intact");
        JSONObject wire=new JSONObject().put("action","chat").put("text","路线距离");
        AiSkillRouter.prepare(wire,state,System.currentTimeMillis(),ZoneId.systemDefault());
        JSONArray messages=BailianHttp.body("test-model",wire,false).getJSONArray("messages");
        check(messages.getJSONObject(messages.length()-1).getString("content").contains("walk_est"),"Real chat request includes measured and estimated sources");
        LocationRules.poiChoice(state,action.put("choice","yes").put("index",1));
        check(start.getDouble("lon")==110.002&&start.getBoolean("poi_confirmed")&&CampusRules.routeRecord(graph,from,to)==null,"Second POI accepted; stale routes cleared");
    }
    private static void mapLifecycle()throws Exception{
        JSONObject state=agenda(new JSONArray()),graph=state.getJSONObject("campus_graph");
        for(String name:new String[]{"实验楼","教学楼","运动场","图书馆"})LocationRules.registerPlace(state,new JSONObject().put("name",name),false);
        JSONObject task=new JSONObject().put("id","former-place").put("kind","flex").put("title","练习").put("location","旧楼");
        state.getJSONArray("tasks").put(task);CampusRules.grow(state);
        check(graph.getJSONArray("nodes").length()==5,"Task creates its own location");
        task.put("location","");CampusRules.grow(state);
        check(graph.getJSONArray("nodes").length()==4&&graph.getJSONArray("edges").length()==6,"Prune orphan and build all six pairs");
        JSONObject p=new JSONObject().put("name","实验楼").put("lat",30).put("lon",110);
        LocationRules.askPoi(state,"实验楼",p);
        JSONObject old=state.getJSONArray("pending_confirmations").getJSONObject(0);
        old.put("status","ignored");
        LocationRules.resetMissingPlaces(state);
        check(!LocationRules.hasPoiCard(state,"实验楼"),"Manual refresh unlocks ignored POI");
        LocationRules.askPoi(state,"实验楼",new JSONArray().put(p).put(new JSONObject(p.toString()).put("lon",111)));
        check(state.getJSONArray("pending_confirmations").getJSONObject(0).getJSONArray("candidates").length()==2,"Fresh multi-candidate confirmation");
        JSONArray actions=new JSONArray().put(new JSONObject().put("type","delete_campus_place").put("summary","删除地点").put("params",new JSONObject().put("name","实验楼")))
            .put(new JSONObject().put("type","refresh_campus_routes").put("summary","重查路线").put("params",new JSONObject()));
        JSONArray effects=ActionExecutor.apply(state,actions,System.currentTimeMillis(),ZoneId.systemDefault());
        graph=state.getJSONObject("campus_graph");
        check(graph.getJSONArray("nodes").length()==3&&graph.getJSONArray("edges").length()==3&&!LocationRules.hasPoiCard(state,"实验楼")
            &&effects.getJSONObject(0).getString("type").equals("refresh_campus_routes"),"Delete and dispatch refresh after confirmation");
    }
    private static void timelineTransactions()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-05T02:00:00Z").toEpochMilli(),m=60000;
        JSONObject old=scheduled("old-block","整理资料","flex",now+60*m,25);
        check(!Store.matchesBooking(old,now+30*m)&&Store.matchesBooking(old,now+60*m),"Old widget cannot complete a moved appointment");
        JSONObject water=scheduled("water","讨论课","fixed",now+240*m,60).put("focus_level","water");
        JSONObject hard=scheduled("hard","专业课","fixed",now+300*m,60);
        JSONObject active=scheduled("active","正在练习","flex",now-10*m,25).put("started_at",now-10*m);
        JSONObject solo=scheduled("solo","独立练习","flex",0,30);
        JSONObject placed=scheduled("write","写作提纲","flex",0,20);
        JSONObject state=agenda(new JSONArray().put(old).put(water).put(hard).put(active).put(solo).put(placed));
        JSONObject copy=new JSONObject(state.toString());
        JSONObject target=TaskIntelligence.find(copy.getJSONArray("tasks"),"id","solo");
        target.put("deadline",now+400*m);
        double occupied=LocalMlEngine.deadlineUrgencies(copy,now,zone).getJSONObject("solo").getDouble("free_min");
        TaskIntelligence.find(copy.getJSONArray("tasks"),"id","hard").put("cancelled",true);
        double freed=LocalMlEngine.deadlineUrgencies(copy,now,zone).getJSONObject("solo").getDouble("free_min");
        check(freed==occupied+60,"Cancelled class releases exactly its hour before the deadline");
        JSONObject payload=new JSONObject().put("date","2026-12-05")
            .put("schedule_assignments",new JSONArray().put(new JSONObject().put("id","write").put("start",now+240*m).put("end",now+260*m))
                .put(new JSONObject().put("id","solo").put("start",now+570*m).put("end",now+600*m)))
            .put("unplaced_ids",new JSONArray().put("old-block"))
            .put("expected",new JSONObject().put("write",new JSONObject().put("start",0).put("length",20*m))
                .put("solo",new JSONObject().put("start",0).put("length",30*m))
                .put("old-block",new JSONObject().put("start",now+60*m).put("length",25*m)))
            .put("preference_signals",new JSONArray().put(new JSONObject().put("id","write").put("kind","drag"))
                .put(new JSONObject().put("id","old-block").put("kind","unplace")).put(new JSONObject().put("id","solo").put("kind","tap")));
        JSONObject bad=new JSONObject(payload.toString());
        bad.getJSONArray("schedule_assignments").getJSONObject(1).put("start",now+300*m).put("end",now+330*m);
        String before=state.toString();
        try{TaskIntelligence.applyTimeline(state,bad,now,zone);throw new AssertionError("Hard course conflict was accepted");}
        catch(IllegalArgumentException expected){check(state.toString().equals(before),"One conflict rolls back the whole batch and preference updates");}
        for(long minute:new long[]{105,770}){
            JSONObject manual=new JSONObject(before);
            JSONObject rest=new JSONObject(payload.toString());
            rest.getJSONArray("schedule_assignments").getJSONObject(1).put("start",now+minute*m).put("end",now+(minute+30)*m);
            TaskIntelligence.applyTimeline(manual,rest,now,zone);
            check(TaskIntelligence.find(manual.getJSONArray("tasks"),"id","solo").getLong("start")==now+minute*m,
                "Manual bookings may use lunch and late rest time");
        }
        bad.getJSONArray("schedule_assignments").getJSONObject(1).put("start",now+825*m).put("end",now+855*m);
        try{TaskIntelligence.applyTimeline(state,bad,now,zone);throw new AssertionError("Cross-midnight timeline move was accepted");}
        catch(IllegalArgumentException expected){check(state.toString().equals(before),"Cross-midnight rejection is atomic");}
        JSONObject locked=new JSONObject().put("date","2026-12-05").put("schedule_assignments",new JSONArray())
            .put("unplaced_ids",new JSONArray().put("active")).put("expected",new JSONObject().put("active",new JSONObject().put("start",now-10*m).put("length",25*m)))
            .put("preference_signals",new JSONArray().put(new JSONObject().put("id","active").put("kind","unplace")));
        try{TaskIntelligence.applyTimeline(state,locked,now,zone);throw new AssertionError("In-progress task was withdrawn");}
        catch(IllegalArgumentException expected){check(state.toString().equals(before),"In-progress lock is atomic");}
        JSONObject commuteTrial=new JSONObject(state.toString());
        for(JSONObject task:TaskIntelligence.tasks(commuteTrial)){
            if("hard".equals(task.optString("id")))task.put("location","实验楼");
            if("solo".equals(task.optString("id")))task.put("location","图书馆");
        }
        JSONObject commuteMove=new JSONObject(payload.toString());
        commuteMove.getJSONArray("schedule_assignments").getJSONObject(1).put("start",now+360*m).put("end",now+390*m);
        try{TaskIntelligence.applyTimeline(commuteTrial,commuteMove,now,zone);throw new AssertionError("Missing transfer");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("通勤"),"Manual timeline checks adjacent travel");}
        TaskIntelligence.applyTimeline(state,payload,now,zone);
        state=StateV2.migrate(TaskArchive.compactJson(state));
        JSONArray rows=state.getJSONArray("tasks");
        check(TaskIntelligence.find(rows,"id","write").getBoolean("water_friendly")
            &&TaskIntelligence.find(rows,"id","solo").getLong("start")==now+570*m
            &&TaskIntelligence.find(rows,"id","old-block").isNull("start")
            &&TaskIntelligence.find(rows,"id","old-block").getString("chain_state").equals("ready")
            &&TaskIntelligence.find(rows,"id","active").getLong("start")==now-10*m,"Water, ordinary, returned and locked tasks are persisted");
        JSONArray weights=state.getJSONObject("ml_state").getJSONArray("manual_slot_prefs");
        check(weights.length()==4&&weights.optInt(0)<0&&weights.optInt(1)>0&&weights.optInt(2)>0&&weights.optInt(3)>0
            &&state.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length<TaskArchive.MAX_BYTES,"Manual preferences persist within budget");
        JSONObject chat=new JSONObject().put("text","查看今日安排").put("action","chat").put("history",new JSONArray()
                .put(new JSONObject().put("at",now-2*m).put("role","user").put("content","之前怎么排？").put("turn_id","old-turn"))
                .put(new JSONObject().put("at",now-m).put("role","assistant").put("content","原来的安排").put("turn_id","old-turn"))),
            plan=new JSONObject().put("action","plan").put("tasks",new JSONArray().put(new JSONObject().put("id","old-block").put("start","stale")));
        AiSkillRouter.prepare(chat,state,now,zone);
        AiSkillRouter.preparePlan(plan,state,now,zone);
        JSONObject wireChat=finalMessage(chat),wirePlan=finalMessage(plan);
        for(JSONObject ctx:new JSONObject[]{wireChat,wirePlan}){
            JSONArray todos=ctx.getJSONArray("open_todos"),slots=ctx.getJSONArray("free_slots");
            check(TaskIntelligence.find(todos,"id","old-block").isNull("start")
                &&TaskIntelligence.find(todos,"id","write").optString("start").endsWith("14:00")
                &&ctx.getJSONArray("manual_slot_prefs").toString().equals(weights.toString())
                &&slots.toString().contains("10:15")&&slots.toString().contains("11:30"),"AI wire sees current bookings, freed space and preferences");
        }
        JSONArray messages=BailianHttp.body("example",chat,false).getJSONArray("messages");
        check(wireChat.getString("timeline_receipt").contains("退回待办 1 项")
            &&wireChat.getString("timeline_receipt").contains("已排 2 项")&&wirePlan.getString("timeline_receipt").contains("已排 2 项")
            &&wirePlan.getJSONArray("tasks").getJSONObject(0).isNull("start"),"Receipt and updated candidate reach both AI paths immediately");
        System.out.println("PASS timeline atomic edit, optional meal/rest overlap, water, pool, preferences and immediate AI snapshots");
    }
    private static void bookingTravel()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T07:40:00Z").toEpochMilli(),m=60000;
        String origin="综合教学楼",destination="南区公寓3栋";
        JSONObject course=scheduled("prior","下课","fixed",now-60*m,60).put("location",origin+"301").put("done",true);
        JSONObject later=scheduled("later","下一节","fixed",now+80*m,30).put("location",origin);
        JSONObject state=agenda(new JSONArray().put(course).put(later));
        CampusRules.grow(state);
        JSONObject graph=state.getJSONObject("campus_graph");
        CampusRules.saveRoute(graph,CampusRules.id(origin),CampusRules.id(destination),"walk","walking",24,1600);
        CampusRules.saveRoute(graph,CampusRules.id(origin),CampusRules.id(destination),"ebike","electrobike",12,1600);
        JSONObject rain=state.getJSONObject("weather_cache");
        rain.put("updated_at",now).put("mode","rain_walk");
        JSONObject proposal=proposedTask("整理笔记","15:40","16:00",false);
        JSONObject params=proposal.getJSONArray("actions").getJSONObject(0).getJSONObject("params");
        params.put("location",destination);
        try{
            ActionExecutor.apply(state,proposal.getJSONArray("actions"),now,zone);
            throw new AssertionError("Instant travel must be rejected");
        }catch(IllegalArgumentException expected){check(state.getJSONArray("tasks").length()==2,"No partial write");}
        ActionExecutor.preflight(state,proposal,"下课后回寝室整理笔记",now,zone);
        check(params.getString("start").endsWith("16:04"),"Preflight allows the full measured walking interval after a finished lesson");
        ActionExecutor.apply(state,proposal.getJSONArray("actions"),now,zone);
        check(state.getJSONArray("tasks").getJSONObject(2).getLong("start")==now+24*m,"Confirmed commute-aware slot saves");
        state.getJSONObject("weather_cache").put("mode","sunny_ebike");
        check(CampusRules.bookingTravel(state,course,params,now,now,zone)==12,"Sunny weather uses bike time");
        System.out.println("PASS across-building booking buffers and current-weather routing");
    }
    private static void capsuleBatchAndManualQuota()throws Exception{
        long now=Instant.parse("2026-12-03T05:00:00Z").toEpochMilli();
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        JSONObject state=agenda(new JSONArray()),capsules=state.getJSONObject("capsules");
        capsules.put("items",new JSONArray().put(new JSONObject().put("title","上一批")));
        JSONArray refreshed=new JSONArray().put(new JSONObject().put("title","ＡＩ · 新模型").put("summary","第一条"))
            .put(new JSONObject().put("title","ai新模型！").put("summary","同一条"))
            .put(new JSONObject().put("title","编程周报").put("summary","另一条"));
        RssFeeds.replaceCapsules(capsules,refreshed);
        check(capsules.getJSONArray("items").length()==2&&!capsules.toString().contains("上一批")&&!capsules.toString().contains("同一条"),
            "Fetched capsule batch replaces old content and deduplicates punctuation, case and width");
        String plan= BailianHttp.body("example",new JSONObject().put("action","plan"),false).getJSONArray("messages")
            .getJSONObject(0).getString("content");
        check(plan.contains("待结账")&&plan.contains("48 小时")&&plan.contains("priority 降序")&&plan.contains("created_at 升序"),
            "The plan prompt specifies every strict ordering layer");
        JSONObject prepare=new JSONObject().put("type","create_task").put("summary","添加编程练习")
            .put("params",new JSONObject().put("title","编程练习").put("kind","flex").put("duration",30).put("starter_2min","打开项目并运行测试"));
        ActionExecutor.apply(state,new JSONArray().put(prepare),now,zone);
        check(state.getJSONArray("tasks").getJSONObject(0).getString("starter_2min").equals("打开项目并运行测试"),"AI starter reaches the saved task");
        QuotaGoals.save(state,new JSONObject().put("title","校园跑").put("total_count",10).put("duration",25).put("outdoor",true)
            .put("weekday_window","18:00-20:00").put("weekend_window","08:00-21:00"),0);
        JSONObject goal=state.getJSONArray("quota_goals").getJSONObject(0);
        String id=goal.getString("id");
        goal.put("completed_count",3);
        state.getJSONObject("weather_cache").put("updated_at",now).put("mode","rain_walk");
        check(QuotaGoals.pendingReasons(state,now,zone).getString(id).contains("天气"),"Unscheduled goal exposes weather reason");
        try{QuotaGoals.scheduleToday(state,id,now,zone);throw new AssertionError("Rain must block manual scheduling");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("天气"),"Manual request explains blocked conditions");}
        state.getJSONObject("weather_cache").put("mode","sunny_ebike");
        QuotaGoals.scheduleToday(state,id,now,zone);
        JSONObject booked=state.getJSONArray("tasks").getJSONObject(1);
        check(booked.getLong("start")==now+6*60*60000&&id.equals(booked.getString("quota_goal_id"))
            &&QuotaGoals.pendingReasons(state,now,zone).isNull(id),"Manual booking finds today's first legal slot after dinner and clears the memo");
        goal.put("max_per_day",2);
        JSONObject move=new JSONObject().put("type","update_task").put("summary","移动一次预约")
            .put("params",new JSONObject().put("task_id",booked.getString("id")).put("start","2026-12-03T20:00"));
        JSONObject chatMove=new JSONObject().put("actions",new JSONArray().put(move));
        ActionExecutor.preflight(state,chatMove,"改到晚上八点",now,zone);
        ActionExecutor.apply(state,chatMove.getJSONArray("actions"),now,zone);
        QuotaGoals.maintain(state,now,zone);
        JSONObject moved=TaskIntelligence.find(state.getJSONArray("tasks"),"id",booked.getString("id"));
        check(moved!=null&&moved.optBoolean("manual_slot")&&moved.getLong("start")==now+7*60*60000
            &&state.getJSONArray("quota_goals").getJSONObject(0).getInt("max_per_day")==2,"Manual quota time survives maintenance");
        System.out.println("PASS capsule batch replacement, strict AI ranking, persisted starter and quota memo/manual booking");
    }
    private static void capsuleTopics()throws Exception{
        ZoneId zone=java.time.ZoneOffset.UTC;
        JSONObject state=agenda(new JSONArray());
        check(state.getJSONObject("capsules").getJSONArray("topics").length()==0,"Old state defaults to no topics");
        JSONArray requested=new JSONArray().put("AI大模型").put("新模型").put("Codex").put("codex");
        JSONObject action=new JSONObject().put("type","set_capsule_topics").put("summary","记住胶囊兴趣")
            .put("params",new JSONObject().put("topics",requested));
        ActionExecutor.apply(state,new JSONArray().put(action),Instant.parse("2026-12-03T04:50:00Z").toEpochMilli(),zone);
        state=StateV2.migrate(TaskArchive.compactJson(state));
        JSONArray saved=state.getJSONObject("capsules").getJSONArray("topics");
        check(saved.length()==3&&saved.getString(2).equals("Codex"),"Capsule topics persist and deduplicate");
        String first="<rss><channel><item><title>普通动态</title></item><item><title>新模型简报</title></item></channel></rss>";
        String second="<rss><channel><item><title>AI大模型发布</title><description>新模型与 Codex</description></item>"
            +"<item><title>同分新模型</title></item></channel></rss>";
        String ranked=RssFeeds.material(saved,first.getBytes(java.nio.charset.StandardCharsets.UTF_8),second.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        check(ranked.startsWith("AI大模型发布")&&ranked.indexOf("新模型简报")<ranked.indexOf("同分新模型")
            &&ranked.indexOf("同分新模型")<ranked.indexOf("普通动态"),"RSS ranks across feeds and preserves tie order");
        action.getJSONObject("params").put("topics",new JSONArray());
        ActionExecutor.apply(state,new JSONArray().put(action),Instant.parse("2026-12-03T04:50:00Z").toEpochMilli(),zone);
        check(state.getJSONObject("capsules").getJSONArray("topics").length()==0,"Empty list clears topics");
        System.out.println("PASS persisted and cleared interests plus stable RSS ranking across feeds");
    }
    private static void longMoveAndMemory()throws Exception{
        ZoneId zone=java.time.ZoneOffset.ofHours(8);
        long now=Instant.parse("2026-12-03T04:50:00Z").toEpochMilli(), afternoon=now+10*60000;
        JSONObject state=agenda(new JSONArray()
            .put(scheduled("lecture","看网课","flex",afternoon,120))
            .put(scheduled("evening","复习","flex",afternoon+360*60000,60)));
        state.getJSONObject("prefs").put("end","23:00");
        JSONObject proposal=proposedTask("计组作业","13:00","14:30",false);
        proposal.getJSONArray("actions").put(waterUpdate("lecture","20:00","22:00"));
        ActionExecutor.preflight(state,proposal,"优先安排计组作业，把看网课挪到晚上",now,zone);
        JSONArray actions=proposal.getJSONArray("actions");
        check(actions.length()==2,"Both the long move and coursework are retained");
        ActionExecutor.apply(state,actions,now,zone);
        JSONArray tasks=state.getJSONArray("tasks");
        check(tasks.getJSONObject(0).getLong("start")==afternoon+435*60000&&tasks.getJSONObject(0).getInt("duration")==120
            &&tasks.getJSONObject(2).getLong("start")==afternoon,"Long move retains 120 minutes and a 15-minute gap");
        JSONObject campus=agenda(new JSONArray()
            .put(scheduled("anchor","课程","fixed",afternoon,40).put("location","示例教学楼"))
            .put(scheduled("experiment","物理实验操作","flex",afternoon+60*60000,30).put("location","212")));
        check(campus.getJSONArray("user_preferences").length()==0,"Old state migrates with empty preference list");
        JSONArray change=new JSONArray()
            .put(new JSONObject().put("type","save_location_alias").put("summary","记住地点").put("params",
                new JSONObject().put("alias","物理实验").put("canonical","致远物理楼")))
            .put(new JSONObject().put("type","save_preference").put("summary","记住偏好").put("params",
                new JSONObject().put("text","作业优先、看网课放最后")));
        ActionExecutor.apply(campus,change,now,zone);
        JSONObject graph=campus.getJSONObject("campus_graph");
        check(TaskIntelligence.find(graph.getJSONArray("nodes"),"name","致远物理楼")!=null
            &&CampusRules.edge(graph.getJSONArray("edges"),CampusRules.id("示例教学楼"),CampusRules.id("致远物理楼")).getInt("walk_min")>0,
            "Alias immediately creates a node and estimated route");
        campus=StateV2.migrate(TaskArchive.compactJson(campus));
        JSONObject chat=new JSONObject().put("action","chat").put("text","安排任务");
        AiSkillRouter.prepare(chat,campus,now,zone);
        JSONArray messages=BailianHttp.body("test-model",chat,false).getJSONArray("messages");
        JSONObject chatData=new JSONObject(messages.getJSONObject(messages.length()-1).getString("content"));
        check(chatData.getJSONArray("user_preferences").getString(0).equals("作业优先、看网课放最后"),"Saved preference reaches the next chat");
        JSONObject image=new JSONObject().put("action","universal_image").put("image_data_url","data:image/jpeg;base64,/9j/2Q==");
        AiSkillRouter.prepareImage(image,campus);
        messages=BailianHttp.body("test-model",image,false).getJSONArray("messages");
        String imageText=messages.getJSONObject(messages.length()-1).getJSONArray("content").getJSONObject(0).getString("text");
        JSONObject imageData=new JSONObject(imageText.substring(imageText.indexOf('{')));
        check(imageData.getJSONObject("location_aliases").getString("物理实验").equals("致远物理楼")
            &&imageData.getJSONArray("user_preferences").length()==1,"Alias and preference are included in multimodal request");
        JSONArray overflow=new JSONArray();
        for(int i=0;i<40;i++)overflow.put(i+String.join("",java.util.Collections.nCopies(70,"字")));
        JSONArray bounded=StateV2.preferences(overflow);
        check(bounded.length()<=30&&bounded.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length<2000,"Preference byte and count bounds");
        System.out.println("PASS long move with rest, immediate alias route, multimodal context and persistent preferences");
    }
}
