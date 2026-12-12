package cn.shunshi.personal;

import java.time.LocalDate;
import java.time.ZoneId;
import org.json.JSONArray;
import org.json.JSONObject;

public class LocalMlEngineTest {
    private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    private static final long M=60000L, D=1440*M;
    private static final LocalDate DAY=LocalDate.of(2026,11,30);
    private static long at(int hour,int minute){return TaskIntelligence.at(DAY,hour*60+minute,ZONE);}
    private static void check(boolean pass,String why){if(!pass)throw new AssertionError(why);}
    private static JSONObject state(JSONObject... tasks)throws Exception{
        return StateV2.migrate(new JSONObject().put("version",2).put("tasks",new JSONArray(tasks)).toString());
    }
    private static JSONObject task(String id,long start,int duration,String kind)throws Exception{
        return new JSONObject().put("id",id).put("title",id).put("kind",kind).put("start",start).put("end",start+duration*M)
            .put("duration",duration).put("priority",2).put("done",false);
    }
    private static void abbreviationDuration()throws Exception{
        JSONObject state=StateV2.migrate("{\"version\":3,\"tasks\":[]}");
        JSONArray history=state.getJSONArray("tasks");
        history.put(new JSONObject().put("kind","flex").put("done",true).put("title","计算机网络任务").put("actual_duration_min",45));
        history.put(new JSONObject().put("kind","flex").put("done",true).put("title","计算机网络作业").put("actual_duration_min",75));
        history.put(new JSONObject().put("kind","flex").put("done",true).put("title","计算机网络预习").put("actual_duration_min",100));
        history.put(new JSONObject().put("kind","flex").put("done",true).put("title","计算机网络作业").put("actual_duration_min",200)
            .put("checkout_type","emergency_paused"));
        check(LocalMlEngine.familyDuration(state,"计网作业")==60,"Word-order abbreviation shares the mean of compatible measured history");
        check(LocalMlEngine.familyDuration(state,"数字电子技术作业")==0,"Unseen family does not borrow unrelated times");
        check(LocalMlEngine.titleSimilarity("数电作业","数字电子技术任务")>.69
            &&LocalMlEngine.titleSimilarity("电数作业","数字电子技术任务")<=.69
            &&LocalMlEngine.titleSimilarity("计网预习","计算机网络作业")==0,"Order and task type constrain matching");
        JSONObject open=new JSONObject().put("id","abbrev-open").put("kind","flex").put("title","中国近现代史纲要任务");
        history.put(open);
        check(ActionExecutor.matchingTodo(state,new JSONObject().put("kind","flex").put("title","近现代史作业"),ZONE)==open,
            "AI action lookup uses the same abbreviation rules for an unseen alias");
    }
    private static void releaseLearning()throws Exception{
        JSONObject state=state(task("one",at(9,0),60,"flex").put("title","计组作业 1"));
        JSONObject row=state.getJSONArray("tasks").getJSONObject(0);
        for(String[] pair:new String[][]{{"计组作业 1","计组作业 2"},{"实验报告（上）","实验报告（下）"},{"第1章 OS 作业","第2章 操作系统作业"}}){
            row.put("title",pair[0]);
            JSONObject proposed=new JSONObject().put("kind","flex").put("title",pair[1]);
            check(ActionExecutor.matchingTodo(state,proposed,ZONE)==null,"Different instance cannot be a duplicate");
            check(LocalMlEngine.taskFamily(state,pair[0]).equals(LocalMlEngine.taskFamily(state,pair[1])),"Instances share effort family");
        }
        for(String[] pair:new String[][]{{"OS 作业","操作系统作业"},{"AI 作业","人工智能作业"},{"计组","计算机组成原理"}}){
            row.put("title",pair[0]);
            check(ActionExecutor.matchingTodo(state,new JSONObject().put("kind","flex").put("title",pair[1]),ZONE)==row,"Equivalent course aliases");
        }
        row.put("title","OS 作业 1");
        TaskIntelligence.checkout(state,row,"need_more","",at(10,0),ZONE,35);
        JSONObject tail=state.getJSONArray("tasks").getJSONObject(1);
        TaskIntelligence.checkout(state,tail,"too_long","",tail.getLong("end"),ZONE,20);
        check(tail.getInt("actual_duration_min")==55&&LocalMlEngine.measured(tail),"Two observed segments total 55");
        JSONObject before=LocalMlEngine.familyEstimate(state,"操作系统作业 2");
        check(before.getInt("count")==1&&before.getInt("minutes")==55,"One completed family observation");
        TaskArchive.remove(state,tail.getString("id"),tail.getLong("end"),ZONE);
        check(before.similar(LocalMlEngine.familyEstimate(state,"操作系统作业 2"))&&state.getJSONObject("weekly_archive").getJSONObject("counts").getInt("0")==1,"Archive retains estimate, N and weekday count");
        JSONObject p=new JSONObject().put("actions",new JSONArray().put(new JSONObject().put("type","create_task").put("summary","记作业")
            .put("params",new JSONObject().put("kind","flex").put("title","操作系统作业 2"))));
        ActionExecutor.preflight(state,p,"记作业",at(13,0),ZONE);
        check(p.getJSONArray("actions").getJSONObject(0).getJSONObject("params").getInt("duration")==before.getInt("minutes"),"Chat uses identical archived estimate");
        JSONObject no=task("未知",at(14,0),60,"flex");state.getJSONArray("tasks").put(no);
        TaskIntelligence.checkout(state,no,"too_long","",at(15,0),ZONE);
        check(no.isNull("actual_duration_min")&&LocalMlEngine.familyDuration(state,"未知")==0&&"long".equals(no.getString("duration_feedback")),"Qualitative feedback never manufactures minutes");
        System.out.println("PASS instance identity, bilingual families, measured continuation, qualitative checkout and archived estimates");
    }
    public static void main(String[] args)throws Exception{
        abbreviationDuration();
        releaseLearning();
        JSONObject draft=task("基础",at(9,0),30,"flex");
        JSONObject state=state(draft),model=state.getJSONObject("ml_state");
        check(state.getInt("version")==3&&model.getInt("sample_count")==0,"v2 state upgrades and starts cold");
        check(LocalMlEngine.predict(model,draft,7,at(9,0),ZONE).getInt("pred_duration_min")==30,"Cold estimate uses planned duration");
        check(LocalMlEngine.recommend(model,3,4,true,true).equals("pure_rest"),"Cold rest for low energy");
        for(int i=0;i<25;i++)LocalMlEngine.reward(model,"micro_todo",8,4,1);
        check(LocalMlEngine.recommend(model,8,4,true,true).equals("micro_todo"),"LinUCB learns from acceptance");
        JSONObject forgot=task("忘记",at(9,0),30,"flex").put("started_at",at(9,0));
        TaskIntelligence.checkout(state,forgot,"on_time_forgot","",at(11,7),ZONE);
        check(forgot.getLong("completedAt")==at(9,30)&&forgot.isNull("actual_duration_min")&&forgot.getInt("estimated_duration_min")==30&&forgot.getDouble("sample_confidence")==.25
            &&model.optDouble("effective_samples",0)==0,"Scheduled duration remains an estimate excluded from training");
        JSONObject paused=task("急事",at(9,0),30,"flex").put("started_at",at(9,0));
        TaskIntelligence.checkout(state,paused,"emergency_paused","充电",at(9,35),ZONE);
        check(paused.isNull("actual_duration_min")&&paused.getInt("sample_confidence")==0&&model.optDouble("effective_samples",0)==0,"Emergency excluded");
        JSONObject sample=task("有实际耗时",at(9,0),30,"flex").put("started_at",at(9,7)).put("energy_at_start",7)
            .put("completedAt",at(10,15)).put("actual_duration_min",68).put("checkout_type","overtime");
        for(int i=0;i<45;i++)LocalMlEngine.learn(model,sample,ZONE);
        check(LocalMlEngine.predict(model,draft,7,at(9,0),ZONE).getInt("pred_duration_min")>30,"Warm model learns duration");
        JSONObject across=task("跨饭点",at(11,20),20,"flex").put("started_at",at(11,20))
            .put("completedAt",at(14,0)).put("actual_duration_min",160).put("checkout_type","overtime");
        JSONObject clean=LocalMlEngine.defaults();
        check(LocalMlEngine.learn(clean,across,ZONE)&&clean.getDouble("mean_error")<0,"Lunch truncation ignores idle time");
        JSONObject late=task("报告",at(10,15),65,"flex").put("water_friendly",true).put("started_at",at(10,15));
        JSONObject fixed=task("固定课",at(13,0),40,"fixed");
        JSONObject tailState=state(late,fixed);
        late=tailState.getJSONArray("tasks").getJSONObject(0);
        TaskIntelligence.checkout(tailState,late,"split_tail","",at(11,25),ZONE);
        JSONObject tail=tailState.getJSONArray("tasks").getJSONObject(2);
        check(tail.getInt("duration")==33&&tail.optBoolean("water_friendly"),"Ceiling half duration and water-friendly flag");
        check(tail.getLong("start")>=at(13,40)&&tail.getLong("end")<=at(17,30),"Tail avoids lunch and fixed anchors");
        check(tailState.getJSONArray("tasks").getJSONObject(1).getLong("start")==at(13,0),"Fixed start preserved");
        JSONObject early=task("提前",at(9,0),60,"flex").put("started_at",at(9,0));
        TaskIntelligence.checkout(tailState,early,"early","",at(9,30),ZONE);
        check(early.getLong("protected_until")==at(10,0)&&tailState.getJSONObject("meta").getInt("tokens")==25,"Early completion protects free time");
        TaskIntelligence.emergency(state,"充电",at(9,35)+14*D);
        TaskIntelligence.emergency(state,"充电",at(9,35)+28*D);
        JSONObject cycle=state.getJSONArray("emergency_logs").getJSONObject(0);
        check(cycle.getInt("count")==3&&cycle.getDouble("cycle_days")==14&&cycle.getLong("ask_at")==at(9,35)+28*D+Math.round(14*D*.8),"Three occurrences, 80 percent threshold");
        JSONObject weather=new JSONObject().put("temperature_2m",15).put("weather_code",0).put("wind_speed_10m",8);
        check(CampusRules.forecast(weather,at(8,0)).getString("mode").equals("sunny_ebike"),"Clear weather uses bike");
        weather.put("weather_code",61);
        state.put("weather_cache",CampusRules.forecast(weather,at(8,0)));
        check(CampusRules.advice(state,at(8,0)).equals("☂ 带伞"),"Rain umbrella reminder");
        JSONObject commute=draft.put("location","图书馆").put("commute_min",6);
        check(CampusRules.commute(state,commute,at(9,0),ZONE)==15,"Walking default times rain slowdown");
        check(CampusRules.forecast(weather.put("weather_code",73),at(8,0)).getString("condition").equals("snow"),"Snow switches mode");
        check(CampusRules.forecast(weather.put("weather_code",0).put("wind_speed_10m",44),at(8,0)).getString("mode").equals("rain_walk"),"High wind switches mode");
        JSONArray pieces=new JSONArray();
        for(String kind:new String[]{"concept","quiz","mistakes"})pieces.put(new JSONObject().put("title",kind).put("kind",kind).put("duration",25));
        JSONObject review=state();
        TaskIntelligence.createReview(review,new JSONObject().put("pieces",pieces),at(9,0),ZONE);
        JSONArray cards=review.getJSONArray("tasks");
        check(cards.length()==12,"Three pieces at four intervals");
        for(int i=0;i<4;i++)check(TaskIntelligence.day(cards.getJSONObject(i*3).getLong("start"),ZONE)
            .equals(DAY.plusDays(new int[]{1,2,4,7}[i])),"Ebbinghaus stage keeps its target day");
        JSONObject first=cards.getJSONObject(0);long before=first.getLong("start");
        TaskIntelligence.reviewFeedback(review,first,"time",false,at(9,0),ZONE);
        check(first.getLong("start")!=before&&review.getJSONArray("review_feedback_logs").length()==1,"Dislike records reason and moves slot");
        fixedCompletion();
        deadlines();
        earlyRewards();
        durationLearning();
        energyAndDurationFeedback();
        continuationAndPauseWork();
        rssSummary();
        planningAndArchive();
        contentionAndTemplates();
        auditCounterexamples();
        locationAliasesAndLocalWork();
        butlerAndQuota();
        System.out.println("PASS local ML, contention avoidance, blocked-sample exclusion, template learning and detach, AI profile slots and existing regressions");
    }
    private static JSONObject action(String type,JSONObject params)throws Exception{
        return new JSONObject().put("type",type).put("summary",type).put("params",params);
    }
    private static void butlerAndQuota()throws Exception{
        JSONObject old=task("class-first",at(10,0),50,"fixed").put("repeatId","weekly").put("focus_level","hard");
        JSONObject next=task("class-next",at(10,0)+7*D,50,"fixed").put("repeatId","weekly").put("focus_level","hard");
        JSONObject todo=task("todo",at(9,4),30,"flex").put("title","高数复习");
        JSONObject state=state(old,next,todo), prompt=new JSONObject().put("text","帮我把精力调到 6，再把高数水课改期");
        long now=at(9,0);
        AiSkillRouter.prepare(prompt,state,now,ZONE);
        check(prompt.has("life")&&prompt.has("upcoming_schedule")&&prompt.has("open_todos")&&!prompt.has("reward")&&!prompt.has("review")&&!prompt.has("milestones"),"Mixed routes include only their slices");
        for(String[] example:new String[][]{{"你好","casual_companion","milestones"},{"夸夸我","casual_companion","milestones"},
            {"把精力调为五","state_life","life"},{"拆解高数复习目标","review_study","review"},{"兑换奶茶","reward_content","reward"},
            {"什么时候有水课","schedule_ops","upcoming_schedule"},{"我要跑 10 次校园跑","schedule_ops","open_todos"}}){
            JSONObject input=new JSONObject().put("text",example[0]).put("upcoming_schedule",new JSONArray().put("fake")).put("reward",new JSONObject().put("secret",1));
            AiSkillRouter.prepare(input,state,now,ZONE);
            check(input.has(example[2])&&input.has("upcoming_schedule")&&input.has("open_todos")&&input.getJSONObject("life").has("meta")&&
                (example[1].equals("reward_content")==input.has("reward")),"Chosen slice for "+example[0]);
            if("review_study".equals(example[1]))check(input.getJSONObject("review").getJSONArray("related_tasks").length()==1,"Review only related items");
        }
        JSONObject goal=new JSONObject().put("title","校园跑").put("total_count",3).put("duration",25).put("outdoor",true)
            .put("weekday_window","18:00-20:00").put("weekend_window","08:00-21:00").put("max_per_day",1);
        JSONArray batch=new JSONArray().put(action("set_energy",new JSONObject().put("value",6)))
            .put(action("emergency",new JSONObject().put("task_id","").put("reason","临时开会")))
            .put(action("set_course_focus",new JSONObject().put("repeat_id","weekly").put("focus_level","water")))
            .put(action("save_quota_goal",goal)).put(action("set_alarm",new JSONObject().put("hour",12).put("minute",45).put("label","午休")));
        JSONArray effects=ActionExecutor.apply(state,batch,now,ZONE);
        check(effects.length()==1&&effects.getJSONObject(0).getInt("minute")==45,"Alarm returned for OS dispatch after commit");
        check(state.getJSONObject("meta").getInt("energy")==6&&state.getJSONObject("ml_state").getJSONObject("energy_curve").length()==1,"Energy action is manual feedback");
        check(state.getJSONArray("emergency_logs").length()==1&&TaskIntelligence.find(state.getJSONArray("tasks"),"id","todo").getLong("start")>=at(9,10),"Emergency is recorded and future work deferred");
        for(String id:new String[]{"class-first","class-next"})check(TaskIntelligence.find(state.getJSONArray("tasks"),"id",id).optBoolean("water_friendly"),"Entire repeated class moves to water focus");
        check(state.getJSONArray("quota_goals").length()==1&&quotaTasks(state).size()==2,"Quota initialized and only two bookings generated");
        String unchanged=state.toString();
        JSONArray clash=new JSONArray().put(action("set_energy",new JSONObject().put("value",2))).put(action("create_task",new JSONObject()
            .put("kind","flex").put("title","时间冲突").put("duration",20).put("start","2026-11-30T10:10").put("water_friendly",false)));
        try{ActionExecutor.apply(state,clash,now,ZONE);throw new AssertionError("conflicting action succeeded");}
        catch(IllegalArgumentException e){check(e.getMessage().contains("时间冲突")&&state.toString().equals(unchanged),"Conflict rolls back earlier state updates");}

        long friday=at(16,0)+4*D, saturday=at(8,0)+5*D, sunday=at(8,0)+6*D;
        state=state(task("anchor",at(19,0)+4*D,30,"fixed"));
        QuotaGoals.save(state,goal,0);
        state.getJSONObject("weather_cache").put("updated_at",friday).put("days",new JSONObject()
            .put(TaskIntelligence.day(saturday,ZONE).toString(),true));
        QuotaGoals.maintain(state,friday,ZONE);
        java.util.List<JSONObject> bookings=quotaTasks(state);
        check(bookings.get(0).getLong("start")==at(19,30)+4*D&&bookings.get(1).getLong("start")==sunday,
            "Friday avoids meal and class, wet Saturday rolls to Sunday");
        for(int i=1;i<=3;i++){
            JSONObject row=quotaTasks(state).get(0);
            long start=row.getLong("start");
            TaskIntelligence.checkout(state,row,"early","",start+10*M,ZONE);
            QuotaGoals.maintain(state,start+10*M,ZONE);
            QuotaGoals.maintain(state,start+10*M,ZONE);
            check(state.getJSONArray("quota_goals").getJSONObject(0).getInt("completed_count")==i,"Progress updates once per completion");
            check(quotaTasks(state).size()==Math.min(2,3-i),"Rolling bookings stop at total");
        }
    }
    private static java.util.List<JSONObject> quotaTasks(JSONObject state)throws Exception{
        java.util.List<JSONObject> rows=TaskIntelligence.tasks(state);
        rows.removeIf(t->!QuotaGoals.isSession(t)||t.optBoolean("done"));
        rows.sort(java.util.Comparator.comparingLong(t->t.optLong("start")));
        return rows;
    }

    private static void locationAliasesAndLocalWork()throws Exception {
        JSONObject state=state(task("old",at(9,0),20,"fixed").put("location","南区3栋"),
            task("new",at(10,0),20,"fixed").put("location","南区公寓3栋"),
            task("dorm",at(11,0),20,"fixed").put("location","宿舍"),
            task("a",at(13,0),20,"fixed").put("location","综合教学楼A座"),
            task("b",at(14,0),20,"flex").put("location","综合教学楼B座"));
        JSONObject graph=state.getJSONObject("campus_graph");
        JSONArray cards=state.getJSONArray("pending_confirmations");
        JSONObject alias=TaskIntelligence.find(cards,"source","南区3栋");
        JSONObject dorm=TaskIntelligence.find(cards,"source","宿舍");
        check(alias!=null&&dorm!=null&&alias.isNull("status")&&dorm.isNull("status"),"Duplicate and generic locations ask before connecting");
        String old=CampusRules.id("南区3栋"), canonical=CampusRules.id("南区公寓3栋");
        check(CampusRules.edge(graph.getJSONArray("edges"),old,canonical)==null,"Suspected duplicate has no fabricated route");
        graph.getJSONArray("edges").put(new JSONObject().put("from",old).put("to",canonical).put("walk_min",100));
        LocationRules.decide(state,alias.getString("id"),true,"");
        CampusRules.grow(state);
        check(TaskIntelligence.find(graph.getJSONArray("nodes"),"id",old)==null&&
            TaskIntelligence.find(graph.getJSONArray("nodes"),"id",canonical)!=null&&alias.optString("status").equals("confirmed"),"Confirmed names merge");
        for(int i=0;i<graph.getJSONArray("edges").length();i++){
            JSONObject e=graph.getJSONArray("edges").getJSONObject(i);
            check(!old.equals(e.getString("from"))&&!old.equals(e.getString("to"))&&!e.getString("from").equals(e.getString("to")),"False edges removed");
        }
        LocationRules.decide(state,dorm.getString("id"),true,"南区公寓3栋");
        JSONObject task=new JSONObject().put("kind","flex").put("location","3栋");
        check(CampusRules.building(task,graph,state).equals("南区公寓3栋"),"Short alias resolves");
        task.put("location","宿舍");
        check(CampusRules.building(task,graph,state).equals("南区公寓3栋")&&dorm.optString("status").equals("confirmed"),"Generic alias resolves");
        JSONObject from=TaskIntelligence.find(state.getJSONArray("tasks"),"id","a");
        JSONObject wing=TaskIntelligence.find(state.getJSONArray("tasks"),"id","b");
        int walk=CampusRules.commuteFrom(state,wing,at(13,50),ZONE,true,from);
        check(LocationRules.area("综合教学楼A座").equals(LocationRules.area("综合教学楼B座"))
            &&walk>=3&&walk<=5&&TaskIntelligence.find(graph.getJSONArray("nodes"),"name","综合教学楼A座")!=null
            &&TaskIntelligence.find(graph.getJSONArray("nodes"),"name","综合教学楼B座")!=null,"Adjacent wings stay distinct with an indoor wait");
        CampusRules.calibrate(state,wing,7,at(13,50),ZONE);
        check(CampusRules.edge(graph.getJSONArray("edges"),CampusRules.id("综合教学楼A座"),CampusRules.id("综合教学楼B座")).getDouble("walk_min")>4,
            "Indoor duration learns from measured travel");
        task.put("location","").put("title","去打印").put("commute_min",25).put("needs_travel",true).put("outdoor",true);
        check(!TaskIntelligence.errand(task)&&CampusRules.commuteFrom(state,task,at(21,15),ZONE,true,from)==0,"Unspecified location is local work");
    }

    private static void auditCounterexamples()throws Exception{
        JSONObject target=task("due",at(10,0),20,"flex").put("deadline",at(10,25));
        JSONObject active=task("active",at(10,20),35,"flex").put("started_at",at(10,20));
        JSONObject state=state(target,active);
        target=state.getJSONArray("tasks").getJSONObject(0);
        check(at(10,21)+30*M-target.getLong("deadline")==26*M,"Audit extension crossed deadline by 26 minutes");
        expectExtendRejected(state,target,at(10,21),"截止");
        target.remove("deadline");
        expectExtendRejected(state,target,at(10,21),"active");
        JSONObject blocker=state.getJSONArray("tasks").getJSONObject(1);
        blocker.put("done",true).put("protected_from",at(10,25)).put("protected_until",at(10,55));
        expectExtendRejected(state,target,at(10,21),"保护");
        blocker.remove("protected_until");
        blocker.put("done",false).put("kind","fixed");
        expectExtendRejected(state,target,at(10,21),"active");
        blocker.put("kind","flex").put("start",at(10,30)).put("end",at(11,0)).put("deadline",at(11,0)).remove("started_at");
        expectExtendRejected(state,target,at(10,21),"无法");
        blocker.remove("deadline");
        TaskIntelligence.checkout(state,target,"extend","",at(10,21),ZONE);
        check(target.getLong("end")==at(10,51)&&blocker.getLong("start")>=at(10,51),"Valid extension and moved appointment commit together");

        for(String choice:new String[]{"split_tail","emergency_paused"}){
            JSONObject parent=task("core",at(11,5),20,"flex").put("deadline",at(11,45)).put("outdoor",true)
                .put("needs_travel",true).put("chain_id","trail").put("chain_step",2);
            JSONObject post=task("post",at(16,0),30,"flex").put("chain_id","trail").put("chain_step",3).put("chain_state","locked");
            state=state(parent,post);
            parent=state.getJSONArray("tasks").getJSONObject(0);
            post=state.getJSONArray("tasks").getJSONObject(1);
            TaskIntelligence.checkout(state,parent,choice,"",at(11,25),ZONE);
            JSONObject tail=state.getJSONArray("tasks").getJSONObject(2);
            check(at(13,30)-parent.getLong("deadline")==105*M,"Audit tail used to run 105 minutes past deadline");
            check(tail.isNull("start")&&tail.getLong("deadline")==parent.getLong("deadline")
                &&tail.getBoolean("outdoor")&&tail.getBoolean("needs_travel")&&tail.getInt("chain_step")==2
                &&tail.getString("chain_id").equals("trail"),"Continuation retains hard constraints and returns to the memo list");
            StateV2.updateChains(state,at(11,26));
            check(post.getString("chain_state").equals("locked"),"Continuation prevents early chain unlock");
            TaskIntelligence.checkout(state,tail,"early","",at(11,40),ZONE);
            StateV2.updateChains(state,at(11,41));
            check(post.getString("chain_state").equals("ready"),"Completing final continuation unlocks the post step");
        }
        state=state(task("meal",at(10,0),30,"flex"));
        target=state.getJSONArray("tasks").getJSONObject(0);
        check(TaskIntelligence.place(state,target,at(11,30),ZONE,false,0)&&target.getLong("start")==at(13,0),"Native planner shares lunch red line");

        JSONObject model=LocalMlEngine.defaults(), sample=task("inferred",at(9,0),40,"flex")
            .put("completedAt",at(9,20)).put("actual_duration_min",20).put("checkout_type","early").put("sample_confidence",.6);
        double cold=LocalMlEngine.predict(model,sample,7,at(9,0),ZONE).getDouble("procrastination_risk");
        for(int i=0;i<80;i++)LocalMlEngine.learn(model,sample,ZONE);
        check(model.getDouble("effective_samples")>39&&model.getDouble("risk_effective_samples")==0
            &&LocalMlEngine.predict(model,sample,7,at(9,0),ZONE).getDouble("procrastination_risk")==cold,"Duration-only samples do not warm risk");
        JSONObject arms=model.getJSONObject("linucb").put("count",30);
        LocalMlEngine.reward(model,"pure_rest",8,4,1);
        arms.put("capsule",new JSONObject().put("inverse",new JSONArray().put(new JSONArray().put("NaN"))).put("b",new JSONArray()));
        LocalMlEngine.recommend(model,8,4,true,true);
        check(!arms.has("capsule")&&arms.has("pure_rest"),"Malformed non-finite arm resets locally");
        arms.put("capsule",new JSONObject().put("inverse",new JSONArray("[[-1,0,0,0],[0,1,0,0],[0,0,1,0],[0,0,0,1]]"))
            .put("b",new JSONArray("[0,0,0,0]")));
        LocalMlEngine.reward(model,"capsule",9,4,1);
        check(Double.isFinite(arms.getJSONObject("capsule").getJSONArray("inverse").getJSONArray(0).getDouble(0)),"Bad update matrix recovers safely");

        state=state(task("print",at(11,20),20,"flex"),task("mini",at(10,0),10,"flex").put("start",JSONObject.NULL).put("end",JSONObject.NULL));
        target=state.getJSONArray("tasks").getJSONObject(0);
        ResourceContention.delay(state,target,30,at(11,27),ZONE,"same-action");
        ResourceContention.delay(state,target,30,at(11,27),ZONE,"same-action");
        check(state.getJSONArray("contention_logs").length()==1,"Confirmed retry is idempotent");
        check(ResourceContention.shortTask(state,target,at(11,27),ZONE)==null,"Short blocked task cannot cross 11:30");
        long start=target.getLong("start");
        TaskIntelligence.start(state,target,start,ZONE);
        TaskIntelligence.checkout(state,target,"early","",start+5*M,ZONE);
        model=state.getJSONObject("ml_state");
        check(!target.optBoolean("external_blocked")&&model.getInt("sample_count")==1&&model.getDouble("risk_effective_samples")==1,"Rescheduled start restores clean training");
        long current=at(8,0);
        check(!CampusRules.forecastDue("campus","campus",current-149*M,"",0,current)
            &&CampusRules.forecastDue("campus","campus",current-150*M,"",0,current),"Success cache lasts 150 minutes");
        check(!CampusRules.forecastDue("campus","",0,"campus",current-9*M,current)
            &&CampusRules.forecastDue("campus","",0,"campus",current-10*M,current)
            &&CampusRules.forecastDue("other","",0,"campus",current-1*M,current),"Failure backs off 10 minutes only at the same coordinates");
        state=state(task("cancelled",at(7,30),20,"fixed").put("cancelled",true).put("location","缺席楼"));
        check(TaskIntelligence.previousCourse(state,current)==null,"Cancelled classes cannot be a route origin");
        CampusRules.grow(state);
        check(state.getJSONObject("campus_graph").getJSONArray("nodes").length()==0,"Cancelled classes do not create campus nodes");
        state.getJSONObject("ml_state").put("peak_factor",1.2);
        JSONObject travel=task("travel",current,30,"flex").put("started_at",current).put("location","图书馆").put("commute_min",10)
            .put("weather_mode","rain_walk").put("est_commute_min",30);
        CampusRules.calibrate(state,travel,30,current,ZONE);
        check(Math.abs(state.getJSONObject("ml_state").getDouble("peak_factor")-1.2)<1e-9,"Rain factor removed from both fallback operands");
    }
    private static void expectExtendRejected(JSONObject state,JSONObject target,long now,String reason)throws Exception{
        String snapshot=state.toString();
        try{TaskIntelligence.checkout(state,target,"extend","",now,ZONE);throw new AssertionError("extension should fail");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains(reason)&&state.toString().equals(snapshot),"Extension rejects "+reason+" without mutation");}
    }
    private static void contentionAndTemplates()throws Exception{
        JSONObject todo=task("打印实验记录",at(12,0),20,"flex"),state=state(todo);
        todo=state.getJSONArray("tasks").getJSONObject(0);
        JSONObject model=state.getJSONObject("ml_state");
        long now=at(12,5);
        ResourceContention.record(state,todo,now-7*D,ZONE);
        ResourceContention.record(state,todo,now,ZONE);
        JSONArray weekly=ResourceContention.heat(state,todo,ZONE);
        check(weekly.length()==1&&weekly.getJSONObject(0).getInt("weekday")==DAY.getDayOfWeek().getValue(),"Weekly repeated resource bucket");
        ResourceContention.record(state,todo,now-D,ZONE);
        JSONArray daily=ResourceContention.heat(state,todo,ZONE);
        check(daily.length()==1&&daily.getJSONObject(0).getInt("weekday")==0&&ResourceContention.hits(daily,at(12,0),at(12,30),ZONE),"Daily resource heat");
        JSONObject learner=new JSONObject(model.toString());
        ResourceContention.delay(state,todo,30,now,ZONE,"delay-one");
        check(todo.optBoolean("external_blocked")&&todo.getInt("sample_confidence")==0&&model.similar(learner)
            &&state.getJSONObject("meta").getInt("tokens")==0,"Rescheduling has no penalty or training");
        todo.put("checkout_type","early").put("actual_duration_min",10).put("started_at",at(9,0)).put("completedAt",at(9,10));
        check(!LocalMlEngine.learn(model,todo,ZONE)&&model.similar(learner),"Blocked observations are excluded even if old timestamps remain");
        TaskIntelligence.place(state,todo,at(12,10),ZONE,false,0);
        check(!ResourceContention.hits(daily,todo.getLong("start"),TaskIntelligence.end(todo),ZONE),"On-device planner avoids hot times");
        for(int i=0;i<120;i++)ResourceContention.record(state,todo,now+i*D,ZONE);
        check(state.getJSONArray("contention_logs").length()==100,"Contention log is bounded");

        JSONObject topics=state();
        String tag="物理实验";
        for(int round=0;round<2;round++){
            JSONArray tasks=topics.getJSONArray("tasks");
            tasks.put(task("core"+round,at(10,0)+round*D,60,"fixed").put("title",tag).put("topic_tag",tag).put("topic_role","core"));
            tasks.put(task("pre"+round,at(9,0)+round*D,15,"flex").put("title","预习").put("topic_tag",tag).put("topic_role","pre"));
            tasks.put(task("post"+round,at(11,0)+round*D,30,"flex").put("title","实验报告").put("topic_tag",tag).put("topic_role","post"));
            TopicTemplates.observe(topics,now+round*D);
            check(topics.getJSONArray("chain_templates").length()==round,"Two distinct observed overlaps are needed");
        }
        JSONArray items=topics.getJSONArray("chain_templates").getJSONObject(0).getJSONArray("items");
        check(items.length()==2&&topics.getJSONArray("tasks").length()==6,"Learn a template without auto-creating companions");
        JSONArray tasks=topics.getJSONArray("tasks");
        TopicTemplates.deleted(topics,tasks.getJSONObject(1));
        TopicTemplates.deleted(topics,tasks.getJSONObject(4));
        check(TaskIntelligence.find(items,"title","预习").optBoolean("disabled")
            &&!TaskIntelligence.find(items,"title","实验报告").optBoolean("disabled"),"Two deletions detach only one companion");
        JSONObject core=task("confirmCore",at(14,0),60,"fixed").put("topic_tag",tag).put("topic_role","core");
        tasks.put(core);
        String item=TaskIntelligence.find(items,"title","实验报告").getString("id");
        TopicTemplates.apply(topics,core,new JSONArray().put(item),new JSONArray().put(item),false);
        check(topics.getJSONArray("tasks").length()==8&&core.getInt("chain_step")==2,"Confirmation adds only the chosen companion");
        check(AiProfiles.LIMIT==3&&AiProfiles.PROVIDERS.length==7,"Provider catalog and three slots");
        java.util.Map<String,String> pref=new java.util.HashMap<>();
        for(int i=0;i<3;i++){
            pref.put(AiProfiles.name(i,"model"),BailianEndpoint.model(AiProfiles.MODELS[i+1]));
            BailianEndpoint.normalize(AiProfiles.BASES[i+1]);
        }
        check(pref.get(AiProfiles.name(1,"model")).equals("deepseek-flash")
            &&pref.get(AiProfiles.name(0,"model")).equals(BailianEndpoint.DEFAULT_MODEL)
            &&!AiProfiles.name(2,"encryptedKey").equals(AiProfiles.name(1,"encryptedKey")),"Switching selects an isolated preset slot, including the legacy slot");
    }
    private static void planningAndArchive()throws Exception{
        JSONObject state=state(), print=task("取快递和打印",at(21,0),20,"flex").put("location","快递站");
        state.getJSONObject("prefs").put("end","22:45");
        check(TaskIntelligence.place(state,print,at(21,3),ZONE,false,0)&&TaskIntelligence.day(print.getLong("start"),ZONE).equals(DAY.plusDays(1)),
            "Night printing must move to daytime even when evening preferences allow booking");
        JSONArray rejected=new JSONArray();
        for(int i=0;i<3;i++){
            long old=print.getLong("start"),oldEnd=TaskIntelligence.end(print);
            rejected.put(new JSONArray().put(old).put(oldEnd));
            check(TaskIntelligence.place(state,print,at(21,3),ZONE,false,old,rejected)&&print.getLong("start")>=oldEnd,
                "Each replan skips the entire rejected interval");
        }
        long cutoff=at(10,0), past=cutoff-TaskArchive.AGE;
        JSONObject old=task("旧课",past-30*M,30,"fixed").put("done",true).put("checkout_type","fixed_auto_done").put("completedAt",past);
        JSONObject linked=task("旧实验",past-30*M,30,"fixed").put("done",true).put("chain_id","open-chain").put("completedAt",past);
        JSONObject report=task("未完成报告",at(9,0),30,"flex").put("chain_id","open-chain");
        JSONObject sample=task("已学项目",at(8,0),30,"flex").put("done",true).put("started_at",at(8,0))
            .put("actual_duration_min",20).put("completedAt",at(8,20)).put("checkout_type","early").put("sample_confidence",1);
        JSONObject manual=state(old,linked,report,sample);
        JSONObject model=manual.getJSONObject("ml_state");
        LocalMlEngine.learn(model,sample,ZONE);
        for(int i=0;i<350;i++){
            manual.getJSONArray("event_log").put(new JSONObject().put("i",i));
            manual.getJSONArray("chat_messages").put(new JSONObject().put("id","m"+i));
        }
        TaskArchive.maintain(manual,cutoff,ZONE);
        check(TaskIntelligence.find(manual.getJSONArray("tasks"),"id","旧课")==null
            &&TaskIntelligence.find(manual.getJSONArray("tasks"),"id","旧实验")!=null
            &&manual.getJSONArray("monthly_stats").getJSONObject(0).getInt("fixed")==1,"Age threshold physically prunes only finished chain-free fixed tasks");
        check(manual.getJSONArray("event_log").length()==300&&manual.getJSONArray("chat_messages").length()==100,"Log tails are capped");
        check(TaskArchive.remove(manual,"已学项目",cutoff,ZONE)==1&&model.getInt("sample_count")==1,"Manual archive keeps live model");
        LocalMlEngine.refit(manual,ZONE);
        check(model.getInt("sample_count")==1&&model.getJSONObject("duration_archive").getInt("sample_count")==1,
            "Refit includes compacted observations without duplicating them");
    }
    private static void earlyRewards()throws Exception{
        JSONObject state=state(task("early",at(9,0),80,"flex").put("location","教学楼 A201"),
            task("short",at(14,0),15,"flex").put("location","教学楼 A203"),
            task("far",at(15,0),15,"flex").put("location","运动馆").put("commute_min",45),
            task("class",at(10,30),60,"fixed"));
        JSONArray rows=state.getJSONArray("tasks");
        JSONObject source=rows.getJSONObject(0),meta=state.getJSONObject("meta"),shortTask=rows.getJSONObject(1);
        long now=at(9,40);
        meta.put("energy",3);
        TaskIntelligence.checkout(state,source,"early","",now,ZONE);
        check(source.optBoolean("early_reward")&&source.getInt("reward_granted")==25&&source.getLong("protected_until")==at(10,20),"Early bonus and default protected break right away");
        JSONObject offer=EarlyReward.offer(state,"early",now,ZONE);
        check(offer.getBoolean("rest_only")&&!offer.has("task")&&shortTask.getLong("start")==at(14,0),"Energy below four never pushes a task");
        meta.put("energy",4);
        offer=EarlyReward.offer(state,"early",now,ZONE);
        check("short".equals(offer.getJSONObject("task").getString("id"))&&shortTask.getLong("start")==at(14,0),"Recommend only fitting nearby task without editing timetable");
        EarlyReward.choose(state,"early","short",now,ZONE);
        check(shortTask.optBoolean("double_reward")&&shortTask.getLong("start")==now&&shortTask.getLong("end")==at(9,55)
            &&rows.getJSONObject(3).getLong("start")==at(10,30)&&source.getLong("protected_from")==at(9,55),"Opt-in inserts just the suggestion and preserves other bookings and unused protected time");
        TaskIntelligence.checkout(state,shortTask,"early","",at(9,53),ZONE);
        check(shortTask.getInt("reward_granted")==20&&meta.getInt("tokens")==45,"Accepted task earns double once");
        JSONObject almost=task("almost",at(9,0),30,"flex");
        TaskIntelligence.checkout(state,almost,"early","",at(9,21),ZONE);
        check(!almost.optBoolean("early_reward")&&almost.getInt("reward_granted")==10,"Nine minutes does not trigger early reward");
    }
    private static void energyAndDurationFeedback()throws Exception{
        JSONObject course=task("hard",at(10,0),50,"fixed").put("focus_level","hard");
        JSONObject state=state(course), meta=state.getJSONObject("meta"), model=state.getJSONObject("ml_state");
        JSONObject curve=model.getJSONObject("energy_curve");
        meta.put("energy",3).put("energy_at",at(22,30)-D);
        EnergyClock.refresh(state,at(7,30),ZONE);
        check(meta.getInt("energy")==8,"Cold wake anchor");
        meta.put("energy",5).put("energy_at",at(9,15));
        EnergyClock.refresh(state,at(10,15),ZONE);
        check(meta.getInt("energy")==6,"45 uninterrupted minutes recover one");
        EnergyClock.refresh(state,at(10,50),ZONE);
        EnergyClock.refresh(state,at(10,50),ZONE);
        check(meta.getInt("energy")==5,"Hard course charges only once");
        meta.put("energy_at",at(12,0)).put("energy_nap_start",at(12,0)).put("energy_nap_end",at(12,20));
        EnergyClock.refresh(state,at(12,20),ZONE);
        check(meta.getInt("energy")==6,"20 minute nap restores one");
        meta.put("energy_at",at(13,0)).put("energy_nap_start",at(13,0)).put("energy_nap_end",at(14,30));
        EnergyClock.refresh(state,at(13,55),ZONE);
        EnergyClock.refresh(state,at(14,30),ZONE);
        check(meta.getInt("energy")==8&&curve.length()==0,"90 minute nap restores two, never trains curve");
        LocalMlEngine.energy(model,6,at(7,45),ZONE);
        meta.put("energy",2).put("energy_at",at(23,0));
        EnergyClock.refresh(state,at(7,35)+D,ZONE);
        check(meta.getInt("energy")==6&&Math.abs(curve.getDouble("3")-6)<1e-9,"Personal morning anchor");

        JSONObject work=task("forgot",at(9,0),30,"flex"), tracked=task("estimated",at(9,40),40,"flex");
        state=state(work,tracked);model=state.getJSONObject("ml_state");
        work=state.getJSONArray("tasks").getJSONObject(0);tracked=state.getJSONArray("tasks").getJSONObject(1);
        TaskIntelligence.checkout(state,work,"on_time_forgot","",at(9,35),ZONE);
        TaskIntelligence.reportEarly(state,work,at(9,35)+1000,ZONE);
        check(work.optBoolean("sample_earlier")&&work.getDouble("sample_confidence")==.25&&work.isNull("actual_duration_min")&&work.getInt("estimated_duration_min")==30
            &&model.getInt("sample_count")==0,"Earlier feedback remains qualitative without inventing minutes");
        TaskIntelligence.checkout(state,tracked,"early","",at(10,0),ZONE);
        check(tracked.getDouble("sample_confidence")==0&&tracked.isNull("actual_duration_min")&&tracked.getInt("estimated_duration_min")==20
            &&model.optDouble("effective_samples",0)==0,"Early finish without start remains an estimate");
        double[] earlier={.9,.6,.9,.9}, betterEnergy={.6,1,.9,.9};
        check(LocalMlEngine.reviewScore(model,earlier)>LocalMlEngine.reviewScore(model,betterEnergy),"Earlier slot initially ranks first");
        for(int i=0;i<3;i++)LocalMlEngine.reviewFeedback(model,"",true,betterEnergy);
        check(LocalMlEngine.reviewScore(model,betterEnergy)>LocalMlEngine.reviewScore(model,earlier),
            "Positive reviews reinforce the strongest dimension enough to change rank");
    }

    private static void continuationAndPauseWork()throws Exception {
        JSONObject state=state(task("draft",at(9,0),60,"flex").put("title","报告练习"));
        JSONObject original=state.getJSONArray("tasks").getJSONObject(0);
        TaskIntelligence.checkout(state,original,"need_more","",at(10,0),ZONE);
        Store.validate(TaskArchive.compactJson(state));
        JSONObject tail=state.getJSONArray("tasks").getJSONObject(1);
        check(tail.getInt("duration")==30&&tail.getLong("accumulated_min")==60&&tail.getLong("start")>=at(10,0)
            &&original.getString("continuation_task_id").equals(tail.getString("id")),"Continuation persists with the previous segment and its remaining estimate");
        JSONObject finishedState=new JSONObject(state.toString());
        JSONObject finishedTail=finishedState.getJSONArray("tasks").getJSONObject(1);
        TaskIntelligence.checkout(finishedState,finishedTail,"on_time_forgot","",tail.getLong("end"),ZONE);
        check(finishedTail.isNull("actual_duration_min")&&finishedTail.getDouble("estimated_duration_min")==90&&finishedTail.getDouble("sample_confidence")==.25,
            "A routine checkout settles both segments at the original low confidence");
        JSONObject context=new JSONObject().put("action","chat").put("text","今天完成了什么");
        AiSkillRouter.prepare(context,state,at(10,0),ZONE);
        check(context.getInt("completed_today_total")==0,"A continued segment is not a completed task");
        TaskIntelligence.pauseWork(state,tail,"micro",at(10,0),ZONE);
        check(tail.getString("starter_2min").contains("两分钟"),"A micro-start leaves a clear next action");
        TaskIntelligence.pauseWork(state,tail,"pool",at(10,0),ZONE);
        check(tail.isNull("start")&&tail.getString("chain_state").equals("ready")&&tail.getLong("accumulated_min")==60,
            "Returning a continuation to the pool retains its accumulated effort");
        Store.validate(TaskArchive.compactJson(state));
        System.out.println("PASS valid continuation persistence, completion counts, micro-start and return to pool");
    }

    private static void rssSummary()throws Exception {
        String feed="<rss><channel><item><title>科学 &amp; 技术</title><description><![CDATA[<p>摘要</p><script>ignore()</script>]]></description>"
            +"</item></channel></rss>";
        check(RssFeeds.parse(feed.getBytes(java.nio.charset.StandardCharsets.UTF_8)).get(0).equals("科学 & 技术 — 摘要"),
            "RSS HTML yields plain text only");
        String atom="<feed xmlns='http://www.w3.org/2005/Atom'><entry><title>观察</title><summary>新发现</summary></entry></feed>";
        check(RssFeeds.parse(atom.getBytes(java.nio.charset.StandardCharsets.UTF_8)).get(0).equals("观察 — 新发现"),"Atom summary");
        check(RssFeeds.sources(null).length()==3&&RssFeeds.sources(new JSONArray()).length()==0,"Default and explicitly disabled RSS sources");
        boolean rejected=false;
        try{RssFeeds.parse(("<!DOCTYPE rss [<!ENTITY x SYSTEM 'file:///no'>]>"+feed).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        catch(org.xml.sax.SAXException expected){rejected=true;}
        check(rejected,"Feeds cannot load external entities");
        JSONObject state=state();
        state.getJSONObject("capsules").put("auto_window","23:50–00:20");
        check(RssFeeds.windowDay(state,at(0,0)+D,ZONE).equals(DAY.toString())&&RssFeeds.windowDay(state,at(0,20)+D,ZONE).isEmpty(),
            "Midnight collection window is bounded and belongs to the starting day");
        String dated="<feed><entry><title>旧</title><updated>2026-11-29T01:00:00Z</updated></entry>"
            +"<entry><title>新</title><updated>2026-11-30T01:00:00Z</updated></entry></feed>";
        check(RssFeeds.parse(dated.getBytes(java.nio.charset.StandardCharsets.UTF_8)).get(0).equals("新"),"Latest feed entry comes first");
    }

    private static void durationLearning()throws Exception{
        JSONObject state=state(task("reported",at(9,0),40,"flex"));
        JSONObject task=state.getJSONArray("tasks").getJSONObject(0), model=state.getJSONObject("ml_state");
        TaskIntelligence.checkout(state,task,"on_time_forgot","",at(10,10),ZONE);
        check(task.getDouble("sample_confidence")==.25&&model.optDouble("effective_samples",0)==0,"Weak default evidence");
        TaskIntelligence.correctDuration(state,task,25,ZONE);
        check(task.getDouble("sample_confidence")==1&&task.getInt("actual_duration_min")==25&&model.getDouble("effective_samples")==1
            &&model.getInt("sample_count")==1,"Correction replaces the weak sample");
        JSONObject low=LocalMlEngine.defaults(), high=LocalMlEngine.defaults(), weak=LocalMlEngine.defaults(), proposed=task("study",at(9,0),100,"flex");
        JSONObject shorter=new JSONObject(proposed.toString()).put("started_at",at(9,0)).put("completedAt",at(10,5))
            .put("actual_duration_min",65).put("checkout_type","early");
        JSONObject longer=new JSONObject(proposed.toString()).put("started_at",at(9,0)).put("completedAt",at(11,15))
            .put("actual_duration_min",135).put("checkout_type","overtime");
        LocalMlEngine.learn(low,shorter,ZONE); LocalMlEngine.learn(high,longer,ZONE);
        LocalMlEngine.learn(weak,new JSONObject(longer.toString()).put("sample_confidence",.25),ZONE);
        double down=-low.getJSONArray("duration_weights").getDouble(0), up=high.getJSONArray("duration_weights").getDouble(0);
        check(Math.abs(up-2*down)<.000001&&Math.abs(up/4-weak.getJSONArray("duration_weights").getDouble(0))<.000001,"Asymmetry and confidence are multiplicative");
        for(int i=0;i<150;i++)LocalMlEngine.learn(low,new JSONObject(shorter.toString()).put("actual_duration_min",10),ZONE);
        JSONObject estimate=LocalMlEngine.predict(low,proposed,7,at(9,0),ZONE);
        check(estimate.getInt("mu")>=65&&estimate.getInt("min_duration")==Math.max(5,estimate.getInt("mu")-estimate.getInt("sigma"))
            &&estimate.getInt("max_duration")==estimate.getInt("mu")+estimate.getInt("sigma"),"65 percent floor and symmetric range");
        JSONObject anchor=state(task("fixed",at(10,0),50,"fixed"));
        JSONObject flex=new JSONObject(proposed.toString()).put("duration",30);
        check(TaskIntelligence.place(anchor,flex,at(9,0),ZONE,false,0)&&TaskIntelligence.end(flex)-flex.getLong("start")==36*M
            &&flex.getDouble("planning_buffer_min")==0,"Fixed anchor uses mu plus sigma");
        JSONObject idle=state();
        check(TaskIntelligence.place(idle,flex,at(9,0),ZONE,false,0)&&TaskIntelligence.end(flex)-flex.getLong("start")==30*M
            &&flex.getDouble("planning_buffer_min")==3,"Idle uses core and soft half sigma");
        idle.getJSONObject("meta").put("mode","exam");
        check(TaskIntelligence.place(idle,flex,at(9,0),ZONE,false,0)&&TaskIntelligence.end(flex)-flex.getLong("start")==36*M,"Exam books full sigma");
    }
    private static void fixedCompletion()throws Exception{
        JSONObject lab=task("lab",at(8,0),90,"fixed").put("chain_id","chain").put("chain_step",2)
            .put("started_at",at(8,0)).put("actual_duration_min",90);
        JSONObject report=task("report",at(12,0),45,"flex").put("chain_id","chain").put("chain_step",3).put("chain_state","locked");
        JSONObject later=task("later",at(8,30),60,"flex");
        JSONObject state=state(lab,report,later), model=state.getJSONObject("ml_state");
        JSONArray tasks=state.getJSONArray("tasks");
        lab=tasks.getJSONObject(0);
        check(!StateV2.updateChains(state,at(9,29))&&!lab.getBoolean("done"),"Fixed course stays open before end");
        check(!TaskIntelligence.due(lab,at(9,30))&&!StateV2.tasks(state).get(0).checkoutDue(at(9,30)),"Fixed course never enters checkout");
        check(StateV2.updateChains(state,at(9,30))&&lab.getBoolean("done")&&lab.getString("checkout_type").equals("fixed_auto_done")
            &&lab.getLong("completedAt")==at(9,30)&&lab.isNull("actual_duration_min"),"End boundary silently completes and clears trainable duration");
        check("ready".equals(tasks.getJSONObject(1).getString("chain_state")),"Fixed lab completion unlocks report");
        check(TaskIntelligence.due(tasks.getJSONObject(2),at(9,30))&&StateV2.tasks(state).get(2).checkoutDue(at(9,30)),"Only flex still needs checkout");
        check(!StateV2.updateChains(state,at(9,31))&&!LocalMlEngine.learn(model,lab,ZONE)&&model.optInt("sample_count")==0
            &&state.getJSONObject("meta").getInt("tokens")==0&&state.getJSONArray("event_log").length()==0,"Completion is idempotent, quiet and untrained");
    }
    private static void deadlines()throws Exception{
        long now=at(7,0), cutoff=at(9,0)+2*D;
        JSONObject standard=task("standard",at(10,0),120,"flex").put("deadline",cutoff);
        JSONObject water=task("water-friendly",at(10,0),120,"flex").put("deadline",cutoff).put("water_friendly",true);
        java.util.List<JSONObject> data=new java.util.ArrayList<>();
        data.add(standard);data.add(water);
        for(int day=0;day<2;day++){
            data.add(task("morning"+day,at(7,30)+day*D,300,"fixed"));
            data.add(task("afternoon"+day,at(13,0)+day*D,270,"fixed").put("focus_level",day==1?"water":"hard"));
            data.add(task("evening"+day,at(19,0)+day*D,240,"fixed"));
        }
        data.add(task("overlap",at(9,30),120,"fixed"));
        data.add(task("hard-overlap",at(14,30)+D,30,"fixed"));
        data.add(task("exam",at(7,30)+2*D,60,"fixed"));
        data.add(task("already-done",at(8,30)+2*D,30,"fixed").put("done",true));
        JSONObject scores=LocalMlEngine.deadlineUrgencies(state(data.toArray(new JSONObject[0])),now,ZONE);
        check(scores.getJSONObject("standard").getDouble("free_min")==30
            &&scores.getJSONObject("standard").getString("level").equals("critical"),"Full timetable triggers critical above 48 hours");
        check(scores.getJSONObject("water-friendly").getDouble("free_min")==270
            &&scores.getJSONObject("water-friendly").getString("level").equals("soon"),"Water class restores time except its hard overlap");
        JSONObject edge=state(task("sleep",at(20,0),60,"flex").put("deadline",at(7,31)+D),
            task("late",at(20,0),30,"flex").put("deadline",at(23,0)));
        scores=LocalMlEngine.deadlineUrgencies(edge,at(23,0),ZONE);
        check(scores.getJSONObject("sleep").getDouble("free_min")==1,"Sleep ends at 07:30");
        check(scores.getJSONObject("late").getString("level").equals("critical")&&scores.getJSONObject("late").getDouble("free_min")==0,"Deadline boundary is overdue");
        JSONObject ranges=state(task("twelve",at(9,0),15,"flex").put("deadline",now+12*60*M),
            task("forty-eight",at(9,0),15,"flex").put("deadline",now+48*60*M),task("normal",at(9,0),15,"flex").put("deadline",now+49*60*M));
        scores=LocalMlEngine.deadlineUrgencies(ranges,now,ZONE);
        check(scores.getJSONObject("twelve").getString("level").equals("soon")&&scores.getJSONObject("forty-eight").getString("level").equals("soon")
            && scores.getJSONObject("normal").getString("level").equals("normal"),"Twelve and forty-eight-hour thresholds");
    }
}
