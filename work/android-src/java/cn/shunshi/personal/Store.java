package cn.shunshi.personal;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;

public final class Store {
    public static final String CHANGED = "cn.shunshi.personal.STATE_CHANGED";
    private static final String EMPTY = "{\"version\":1,\"prefs\":{\"start\":\"09:00\",\"end\":\"21:00\",\"breakMinutes\":10},\"tasks\":[]}";
    private static String validatedSnapshot;
    private static long nextFixedEnd = Long.MAX_VALUE;
    private static final String BACKUP = "real_state_backup";
    private static String memoryDemo;
    private static long session;
    static synchronized long session() { return session; }
    static boolean inDemo(Context context) { return prefs(context).contains(BACKUP); }
    static synchronized String switchDemo(Context context, boolean enable) {
        SharedPreferences p = prefs(context);
        if (enable && !p.contains("state") && !p.contains(BACKUP)) load(context);
        try {
            switchDemo(p, enable, System.currentTimeMillis(), ZoneId.systemDefault());
            context.sendBroadcast(new Intent(CHANGED).setPackage(context.getPackageName()));
            return "";
        } catch (Exception error) { return "切换失败，请重试"; }
    }
    static synchronized void switchDemo(SharedPreferences p, boolean enable, long now, ZoneId zone) throws Exception {
        if (enable == p.contains(BACKUP)) return;
        SharedPreferences.Editor edit = p.edit();
        if (enable) {
            String original = p.getString("state", null);
            if (original == null) throw new IOException("Missing original state");
            JSONObject demo = StateV2.competitionDemo(now, zone);
            validate(demo);
            String raw = TaskArchive.compactJson(demo);
            writeWorkingState(edit.putString(BACKUP, original), original, raw);
            remember(demo, raw);
        } else {
            String original = p.getString(BACKUP, null);
            if (!edit.remove(BACKUP).remove("demo_notified").putString("state", original).commit()) throw new IOException("Restore failed");
            memoryDemo = null;
            // The first frame after restore gets the original bytes before normal clock maintenance resumes.
            validatedSnapshot = original;
            nextFixedEnd = now + 1000;
        }
        session++;
    }
    private static void writeWorkingState(SharedPreferences.Editor edit, String backup, String raw) throws IOException {
        // When both snapshots would exceed the budget, keep only the recoverable synthetic one in RAM.
        boolean inMemory = backup != null && TaskArchive.storedBytes(backup) + TaskArchive.storedBytes(raw) >= TaskArchive.MAX_BYTES;
        if (inMemory) edit.remove("state"); else edit.putString("state", raw);
        if (!edit.commit()) throw new IOException("State commit failed");
        memoryDemo = inMemory ? raw : null;
    }
    static SharedPreferences prefs(Context context) { return context.getSharedPreferences("shunshi", Context.MODE_PRIVATE); }
    static synchronized String load(Context context) {
        SharedPreferences preferences = prefs(context);
        boolean sandbox=preferences.contains(BACKUP);
        boolean exists=preferences.contains("state") || sandbox;
        String seed=exists?null:loadSeed(context);
        long now=System.currentTimeMillis();
        String raw=exists?preferences.getString("state",null):seed==null?EMPTY:seed;
        if (raw == null && sandbox) {
            try {
                if (memoryDemo == null) memoryDemo = TaskArchive.compactJson(StateV2.competitionDemo(now, ZoneId.systemDefault()));
                raw = memoryDemo;
            } catch (Exception unavailable) { return EMPTY; }
        }
        if (exists&&raw.equals(validatedSnapshot)&&now<nextFixedEnd) return raw;
        try {
            JSONObject state = StateV2.migrate(raw);
            validate(state);
            int oldEnergy=state.getJSONObject("meta").getInt("energy");
            EnergyClock.refresh(state,now,ZoneId.systemDefault());
            boolean refreshed=StateV2.updateChains(state,now)||oldEnergy!=state.getJSONObject("meta").getInt("energy");
            refreshed|=QuotaGoals.maintain(state,now,ZoneId.systemDefault());
            refreshed|=TaskArchive.maintain(state,now,ZoneId.systemDefault());
            String migrated = TaskArchive.compactJson(state);
            if (!exists || !raw.equals(migrated)) writeWorkingState(preferences.edit(),preferences.getString(BACKUP,null),migrated);
            remember(state,migrated);
            if(refreshed)context.sendBroadcast(new Intent(CHANGED).setPackage(context.getPackageName()));
            return migrated;
        } catch (Exception invalid) {
            if(!exists&&seed!=null)try{
                JSONObject empty=StateV2.migrate(EMPTY);
                String value=empty.toString();
                if(preferences.edit().putString("state",value).commit())remember(empty,value);
                return value;
            }catch(Exception ignored){/* Fall back to the original empty state. */}
            return exists?raw:EMPTY;
        }
    }
    private static void remember(JSONObject state,String raw)throws Exception {
        long boundary=Math.min(TaskArchive.nextExpiry(state),state.getJSONObject("meta").optLong("energy_at")+LocalMlEngine.MIN);
        JSONArray tasks=state.optJSONArray("tasks");
        for (int i=0;i<tasks.length();i++) {
            JSONObject task=tasks.optJSONObject(i);
            if ("fixed".equals(task.optString("kind"))&&!task.optBoolean("done")&&task.optLong("start")>0)
                boundary=Math.min(boundary,TaskIntelligence.end(task));
        }
        nextFixedEnd=boundary;
        validatedSnapshot=raw;
    }
    private static String loadSeed(Context context) {
        try (InputStreamReader reader = new InputStreamReader(context.getAssets().open("seed_state.json"),
            StandardCharsets.UTF_8.newDecoder())) {
            StringBuilder raw = new StringBuilder();
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                if (raw.length() + read > StateV2.MAX_JSON_LENGTH) throw new IOException("Seed too large");
                raw.append(buffer, 0, read);
            }
            if (raw.length() > 0 && raw.charAt(0) == '\uFEFF') raw.deleteCharAt(0);
            JSONObject state = StateV2.migrate(raw.toString());
            validate(state);
            String migrated = state.toString();
            return migrated.length() <= StateV2.MAX_JSON_LENGTH ? migrated : null;
        } catch (Exception unavailable) {
            return null;
        }
    }
    private static void validateTime(JSONObject task, String key) throws Exception {
        if (!task.has(key) || task.isNull(key)) return;
        double value = task.getDouble(key);
        if (!Double.isFinite(value) || value <= 0 || value > 253402300799000L) throw new Exception("日期无效");
    }
    static void validate(String raw) throws Exception {
        validate(StateV2.migrate(raw));
    }
    private static void validate(JSONObject state) throws Exception {
        QuotaGoals.validate(state);
        JSONObject meta = state.getJSONObject("meta");
        if (!meta.getString("mode").matches("normal|exam|rest") || meta.getInt("energy") < 1
            || meta.getInt("energy") > 10 || meta.getInt("tokens") < 0 || meta.getInt("streak_days") < 0
            || meta.getInt("leave_cards") < 0) throw new Exception("状态信息无效");
        JSONObject prefs = state.getJSONObject("prefs");
        String start = prefs.getString("start"), end = prefs.getString("end");
        String pattern = "([01][0-9]|2[0-3]):[0-5][0-9]";
        if (!start.matches(pattern) || !end.matches(pattern) || start.compareTo(end) >= 0
            || prefs.getInt("breakMinutes") < 0 || prefs.getInt("breakMinutes") > 60) throw new Exception("可用时间无效");
        JSONArray tasks = state.getJSONArray("tasks");
        if (tasks.length() > 2000) throw new Exception("当前个人版最多保存 2000 项任务，请先导出备份");
        java.util.HashSet<String> ids = new java.util.HashSet<>();
        for (int i=0; i<tasks.length(); i++) {
            JSONObject task = tasks.getJSONObject(i);
            String id=task.getString("id"), kind=task.getString("kind");
            if (id.isEmpty() || id.length()>150 || !ids.add(id) || task.getString("title").trim().isEmpty()
                || task.getString("title").length()>100 || task.getInt("duration")<5 || task.getInt("duration")>720
                || task.getInt("priority")<1 || task.getInt("priority")>3 || !(kind.equals("fixed")||kind.equals("flex"))) throw new Exception("任务信息无效");
            if (task.has("note") && !task.isNull("note") && (!(task.get("note") instanceof String) || task.getString("note").length()>1000)) throw new Exception("任务备注过长");
            if (task.has("repeatId") && !task.isNull("repeatId") && (!(task.get("repeatId") instanceof String) || task.getString("repeatId").trim().isEmpty() || task.getString("repeatId").length()>150)) throw new Exception("重复任务信息无效");
            if (task.has("repeatLabel") && !task.isNull("repeatLabel") && (!(task.get("repeatLabel") instanceof String) || task.getString("repeatLabel").length()>100)) throw new Exception("重复任务说明过长");
            task.getBoolean("done"); validateTime(task,"start"); validateTime(task,"end"); validateTime(task,"deadline");
            if (kind.equals("fixed") && task.isNull("start")) throw new Exception("固定日程缺少时间");
            if (!task.isNull("end") && (task.isNull("start") || task.getLong("end") <= task.getLong("start"))) throw new Exception("结束时间无效");
            validateText(task, "location", 200);
            validateText(task, "starter_2min", 300);
            validateText(task, "chain_id", 150);
            validateText(task, "indoor_alt", 100);
            if(!task.isNull("needs_travel")&&!(task.get("needs_travel") instanceof Boolean)
                ||!task.isNull("place_type")&&!task.getString("place_type").matches("study|dorm|lab|other"))throw new IllegalArgumentException("地点属性无效");
            validateText(task, "parent_task_id", 150);
            validateTime(task,"started_at");
            if(!task.isNull("checkout_type")&&!task.getString("checkout_type").matches("early|on_time_forgot|overtime|emergency_paused|split_tail|continued|fixed_auto_done")
                ||!task.isNull("review_kind")&&!task.getString("review_kind").matches("concept|quiz|mistakes")
                ||!task.isNull("prev_course_focus")&&!task.getString("prev_course_focus").matches("hard|water|none")
                ||!task.isNull("weather_mode")&&!task.getString("weather_mode").matches("sunny_ebike|rain_walk")
                ||!task.isNull("outdoor")&&!(task.get("outdoor") instanceof Boolean)) throw new IllegalArgumentException("学习字段无效");
            if (!task.isNull("focus_level") && !task.getString("focus_level").matches("hard|water")
                || !task.isNull("chain_state") && !task.getString("chain_state").matches("ready|scheduled|locked|done")
                || task.optInt("chain_step") < 0 || task.optInt("chain_step") > 3
                || task.optInt("commute_min") < 0 || task.optInt("commute_min") > 1440
                || !task.isNull("water_friendly") && !(task.get("water_friendly") instanceof Boolean)
                || !task.isNull("is_early_done") && !(task.get("is_early_done") instanceof Boolean)) throw new Exception("任务扩展信息无效");
        }
    }
    private static void validateText(JSONObject task, String key, int max) throws Exception {
        if (!task.isNull(key) && (!(task.get(key) instanceof String) || task.getString(key).length() > max)) throw new Exception("任务扩展文字过长");
    }
    static synchronized String save(Context context, String raw) {
        try {
            JSONObject state = StateV2.migrate(raw);
            validate(state);
            StateV2.updateChains(state, System.currentTimeMillis());
            TopicTemplates.observe(state,System.currentTimeMillis());
            CampusRules.grow(state);
            return write(context, state);
        } catch (Exception error) { return error.getMessage() == null ? "数据无效" : error.getMessage(); }
    }
    private static String write(Context context, JSONObject state)throws Exception {
        QuotaGoals.maintain(state,System.currentTimeMillis(),ZoneId.systemDefault());
        TaskArchive.maintain(state,System.currentTimeMillis(),ZoneId.systemDefault());
        String raw = TaskArchive.compactJson(state);
        SharedPreferences p=prefs(context);
        writeWorkingState(p.edit(), p.getString(BACKUP,null), raw);
        remember(state,raw);
        context.sendBroadcast(new Intent(CHANGED).setPackage(context.getPackageName()));
        return "";
    }
    static synchronized String saveIfCurrent(Context context, String expected, String raw) {
        if (!load(context).equals(expected)) return "日程刚刚更新，请重试";
        return save(context, raw);
    }
    static synchronized String completeBooking(Context context,String id,long start,boolean demo){
        if(inDemo(context)!=demo||start<=0)return "桌面卡片已更新，请查看最新安排";
        try{
            JSONObject state=new JSONObject(load(context));
            JSONObject row=TaskIntelligence.find(state.getJSONArray("tasks"),"id",id);
            if(!matchesBooking(row,start))return "预约已变动，请查看最新安排";
            return complete(context,id,false);
        }catch(Exception unavailable){return "读取预约失败，请打开顺时重试";}
    }
    static boolean matchesBooking(JSONObject row,long start){
        return row!=null&&start>0&&row.optLong("start")==start&&"flex".equals(row.optString("kind"))
            &&!row.optBoolean("cancelled")&&TaskIntelligence.open(row);
    }
    static synchronized String complete(Context context, String id, boolean early) {
        if (id == null) return "未找到任务";
        try {
            JSONObject state = StateV2.migrate(load(context));
            JSONArray tasks = state.getJSONArray("tasks");
            for (int i = 0; i < tasks.length(); i++) {
                JSONObject task = tasks.getJSONObject(i);
                if (!id.equals(task.optString("id"))) continue;
                if (task.optBoolean("done")) return "";
                if(task.optBoolean("cancelled")||!"flex".equals(task.optString("kind")))return "该任务不能手动完成";
                if ("locked".equals(task.optString("chain_state"))) return "任务尚未解锁";
                long now = System.currentTimeMillis();
                TaskIntelligence.checkout(state,task,"early","",now,ZoneId.systemDefault());
                StateV2.updateChains(state, now);
                CampusRules.grow(state);
                return write(context, state);
            }
            return "未找到任务";
        } catch (IllegalArgumentException error) { return error.getMessage(); }
        catch (Exception ignored) { return "完成任务失败，请重试"; }
    }
    interface Update { void apply(JSONObject state)throws Exception; }
    static synchronized String updateSession(Context context,long expected,Update update) {
        return expected==session ? update(context,update) : "日程数据已切换";
    }
    static synchronized String update(Context context,Update update) {
        try {
            JSONObject state=StateV2.migrate(load(context));
            update.apply(state);
            return save(context,state.toString());
        } catch(IllegalArgumentException error){return error.getMessage();}
        catch(Exception error){return "本地更新失败，请重试";}
    }
    static String applyTimeline(Context context,JSONObject input)throws Exception{
        long expected=input.getLong("session");
        return updateSession(context,expected,state->TaskIntelligence.applyTimeline(state,input,System.currentTimeMillis(),ZoneId.systemDefault()));
    }
    static synchronized JSONObject executeActions(Context context,JSONObject input)throws Exception{
        JSONArray[] effects={new JSONArray()};
        String error=update(context,state->effects[0]=applyChatActions(state,input,System.currentTimeMillis(),ZoneId.systemDefault()));
        return new JSONObject().put("error",error).put("effects",error.isEmpty()?effects[0]:new JSONArray());
    }
    static JSONArray applyChatActions(JSONObject state,JSONObject input,long now,ZoneId zone)throws Exception{
        JSONObject message=TaskIntelligence.find(state.getJSONArray("chat_messages"),"id",input.optString("message_id"));
        if(message==null||message.isNull("actions"))throw new IllegalArgumentException("这条动作建议已处理或不存在");
        JSONArray old=message.getJSONArray("actions"),selected=input.getJSONArray("selected"),actions=new JSONArray();
        java.util.Set<Integer> positions=new java.util.HashSet<>();
        for(int i=0;i<selected.length();i++){
            int index=selected.getInt(i);
            if(index<0||index>=old.length()||!positions.add(index))throw new IllegalArgumentException("动作选择无效");
        }
        for(int i=0;i<old.length();i++){
            JSONArray links=old.getJSONObject(i).optJSONArray("requires");
            if(links==null)continue;
            for(int j=0;j<links.length();j++)
                if(positions.contains(i)!=positions.contains(links.getInt(j)))
                    throw new IllegalArgumentException("让路动作须与对应排程一同确认");
        }
        JSONObject choices=input.optJSONObject("duplicate_choices");
        for(int i=0;i<old.length();i++)if(positions.contains(i)){
            JSONObject action=old.getJSONObject(i);
            JSONObject choice=choices==null?null:choices.optJSONObject(Integer.toString(i));
            actions.put(ActionExecutor.resolveDuplicate(state,action,choice,now,zone));
        }
        JSONArray effects=ActionExecutor.apply(state,actions,now,zone),summaries=new JSONArray();
        for(int i=0;i<actions.length();i++){
            String summary=actions.getJSONObject(i).getString("summary").replaceAll("\\s+"," ").trim();
            summaries.put(summary.substring(0,summary.offsetByCodePoints(0,Math.min(60,summary.codePointCount(0,summary.length())))));
        }
        JSONObject consumed=TaskIntelligence.find(state.getJSONArray("chat_messages"),"id",input.getString("message_id"));
        consumed.remove("actions");
        consumed.put("actions_applied",actions.length()).put("actions_applied_summaries",summaries).put("actions_at",now);
        return effects;
    }
    static String intelligence(Context context,JSONObject input) {
        return update(context,state->{
            long now=System.currentTimeMillis();
            ZoneId zone=ZoneId.systemDefault();
            String action=input.getString("action"),id=input.optString("id"),reason=input.optString("reason").trim();
            JSONObject task=TaskIntelligence.find(state.getJSONArray("tasks"),"id",id),model=state.getJSONObject("ml_state");
            if(reason.length()>100) throw new IllegalArgumentException("原因最多 100 字");
            switch(action) {
                case "delete_preference":{
                    String text=input.getString("text");
                    JSONArray saved=state.getJSONArray("user_preferences");
                    for(int i=0;i<saved.length();i++)if(text.equals(saved.getString(i))){saved.remove(i);break;}
                    break;
                }
                case "quota_save":
                    ActionExecutor.apply(state,new JSONArray().put(new JSONObject().put("type","save_quota_goal").put("summary","保存计次目标")
                        .put("params",input.getJSONObject("goal"))),now,zone);
                    break;
                case "course_series_focus":
                    ActionExecutor.apply(state,new JSONArray().put(new JSONObject().put("type","set_course_focus").put("summary","更新重复课程")
                        .put("params",new JSONObject().put("repeat_id",input.getString("repeat_id")).put("focus_level",input.getString("focus_level")))),now,zone);
                    break;
                case "course_series_location":
                    ActionExecutor.apply(state,new JSONArray().put(new JSONObject().put("type","update_task").put("summary","更新整组地点")
                        .put("params",new JSONObject().put("repeat_id",input.getString("repeat_id")).put("location",input.getString("location")))),now,zone);
                    break;
                case "delete_campus_place":LocationRules.deletePlace(state,input.getString("name"));break;
                case "poi_choice":LocationRules.poiChoice(state,input);break;
                case "poi_search":
                    ActionExecutor.apply(state,new JSONArray().put(new JSONObject().put("type","search_poi").put("summary","重新搜索地点")
                        .put("params",new JSONObject().put("name",input.getString("name")).put("keyword",input.getString("keyword")))),now,zone);break;
                case "confirmation_decide":
                    LocationRules.decide(state,id,input.getBoolean("accepted"),input.optString("target"));
                    break;
                case "rss_sources":
                    state.getJSONObject("capsules").put("rss_sources",RssFeeds.sources(input.getJSONArray("sources")));
                    break;
                case "set_capsule_topics":
                    state.getJSONObject("capsules").put("topics",RssFeeds.topics(input.getJSONArray("topics"),true));
                    break;
                case "quota_today":
                    QuotaGoals.scheduleToday(state,id,now,zone);
                    break;
                case "energy_manual": {
                    int energy=input.getInt("value");
                    if(energy<1||energy>10)throw new IllegalArgumentException("精力须在 1–10 之间");
                    state.getJSONObject("meta").put("energy",energy).put("energy_at",now).put("energy_idle_ms",0);
                    LocalMlEngine.energy(model,energy,now,zone);
                    break;
                }
                case "energy_nap": {
                    long until=input.getLong("until");
                    if(until>now&&until-now<=4*60*LocalMlEngine.MIN)
                        state.getJSONObject("meta").put("energy_nap_start",now).put("energy_nap_end",until).put("energy_nap_interrupted",false);
                    break;
                }
                case "pause_work":TaskIntelligence.pauseWork(state,task,input.getString("choice"),now,zone);break;
                case "start":
                case "checkout":
                case "commute":
                case "review_vote":
                case "duration_correct":
                case "duration_early":
                    if(task==null)throw new IllegalArgumentException("未找到任务");
                    if("start".equals(action)) TaskIntelligence.start(state,task,now,zone);
                    else if("checkout".equals(action)) TaskIntelligence.checkout(state,task,input.getString("choice"),reason,now,zone);
                    else if("commute".equals(action)) CampusRules.calibrate(state,task,input.getInt("minutes"),now,zone);
                    else if("duration_early".equals(action)) TaskIntelligence.reportEarly(state,task,now,zone);
                    else if("duration_correct".equals(action)) TaskIntelligence.correctDuration(state,task,input.getInt("minutes"),zone);
                    else TaskIntelligence.reviewFeedback(state,task,reason,input.getBoolean("accepted"),now,zone,
                        input.optJSONArray("rejected_slots")==null?new JSONArray():input.getJSONArray("rejected_slots"));
                    break;
                case "replan_slot":
                    if(task==null||QuotaGoals.isSession(task)||!"flex".equals(task.optString("kind"))||!TaskIntelligence.open(task)
                        ||task.optLong("started_at")>0||TaskIntelligence.due(task,now))throw new IllegalArgumentException("这项任务现在不能换时段");
                    if(!TaskIntelligence.place(state,task,Math.max(now,task.optLong("review_earliest")),zone,
                        !task.isNull("review_kind"),task.optLong("start"),input.getJSONArray("rejected_slots")))
                        throw new IllegalArgumentException("截止前或未来七天内没有其它足够长的合法空档");
                    break;
                case "blocked_delay":
                    if(task==null||QuotaGoals.isSession(task))throw new IllegalArgumentException("任务已不存在");
                    ResourceContention.delay(state,task,input.getInt("minutes"),now,zone,input.optString("action_id"));
                    break;
                case "blocked_short":
                    ResourceContention.takeShort(state,task,input.getString("candidate"),now);
                    break;
                case "template_apply":
                    if(task==null)throw new IllegalArgumentException("日程已不存在");
                    TopicTemplates.apply(state,task,input.getJSONArray("selected"),input.getJSONArray("shown"),input.optBoolean("unbind"));
                    break;
                case "delete_task":
                    if(task==null||QuotaGoals.isSession(task)||task.optBoolean("done")||(!task.isNull("chain_id")&&!task.has("template_item")))
                        throw new IllegalArgumentException("这项任务无法单独删除");
                    TopicTemplates.deleted(state,task);
                    JSONArray remaining=state.getJSONArray("tasks");
                    for(int i=0;i<remaining.length();i++)if(id.equals(remaining.getJSONObject(i).optString("id"))){remaining.remove(i);break;}
                    break;
                case "cancel_fixed":
                    if(task==null||!"fixed".equals(task.optString("kind"))||task.optBoolean("done"))
                        throw new IllegalArgumentException("这节课无法停课");
                    task.put("cancelled",true).put("done",true).put("completedAt",now)
                        .put("chain_state","done").put("sample_confidence",0);
                    break;
                case "archive_completed":
                    if(TaskArchive.remove(state,id,now,zone,input.optBoolean("flex_only"))==0)throw new IllegalArgumentException("没有可清理的已完成任务。进行中的任务链会保留。");
                    break;
                case "early_choice":
                    EarlyReward.choose(state,id,input.optString("candidate"),now,zone);
                    break;
                case "review_add":
                    if(TaskIntelligence.find(state.getJSONArray("benchmark_logs"),"review_batch",id)!=null) return;
                    long start=System.nanoTime();
                    TaskIntelligence.createReview(state,input.getJSONObject("proposal"),now,zone);
                    benchmark(state,new JSONObject().put("review_batch",id).put("action","review_local").put("at",now)
                        .put("local_ms",(System.nanoTime()-start)/1000000d).put("accepted",true));
                    acceptBenchmark(state,id,true);
                    break;
                case "benchmark_vote":
                    acceptBenchmark(state,id,input.getBoolean("accepted"));
                    break;
                case "review_batch_decline":
                    if(id.isEmpty()||id.length()>100)throw new IllegalArgumentException("复习方案已失效");
                    acceptBenchmark(state,id,false);
                    TaskIntelligence.recordReviewDecline(state,id,now);
                    break;
                case "benchmark_local":
                    benchmark(state,new JSONObject().put("id",id).put("action","plan_local").put("at",now)
                        .put("local_ms",LocalMlEngine.clip(input.getDouble("elapsed"),0,10000))
                        .put("ai_tokens",0).put("accepted",JSONObject.NULL));
                    break;
                case "micro_offer": {
                    JSONArray logs=state.getJSONArray("micro_rec_logs");
                    if(TaskIntelligence.find(logs,"id",id)!=null)return;
                    int energy=state.getJSONObject("meta").getInt("energy"), slot=LocalMlEngine.minute(now,zone)/120;
                    boolean todo=TaskIntelligence.tasks(state).stream().anyMatch(t->TaskIntelligence.open(t)
                        &&"flex".equals(t.optString("kind"))&&!t.optBoolean("cancelled")&&!QuotaGoals.isSession(t)
                        &&t.optLong("started_at")==0&&(t.optLong("start")>0?TaskIntelligence.end(t)>now:t.optInt("duration")<=10));
                    String arm=LocalMlEngine.recommend(model,energy,slot,todo,state.getJSONObject("capsules").getJSONArray("items").length()>0);
                    logs.put(new JSONObject().put("id",id).put("arm",arm).put("at",now).put("energy",energy).put("slot",slot).put("reward",JSONObject.NULL));
                    break;
                }
                case "micro_vote": {
                    JSONObject log=TaskIntelligence.find(state.getJSONArray("micro_rec_logs"),"id",id);
                    if(log==null||!log.isNull("reward"))return;
                    int reward=input.getBoolean("accepted")?1:0;
                    String arm=input.optString("arm",log.getString("arm"));
                    if(!arm.matches("pure_rest|capsule|micro_todo"))throw new IllegalArgumentException("未知课间方案");
                    LocalMlEngine.reward(model,arm,log.getInt("energy"),log.getInt("slot"),reward);
                    log.put("arm",arm).put("reward",reward);
                    break;
                }
                case "emergency":
                    if(!reason.isEmpty())TaskIntelligence.emergency(state,reason,now);
                    break;
                case "cycle_vote": {
                    JSONObject log=TaskIntelligence.find(state.getJSONArray("emergency_logs"),"id",id);
                    if(log==null) throw new IllegalArgumentException("未找到周期记录");
                    log.put("cycle_alert",input.getBoolean("accepted")).put("asked_for",log.optLong("ask_at")).put("warned_for",log.optLong("ask_at"));
                    break;
                }
                case "indoor":
                    if(task==null||!TaskIntelligence.open(task)||!task.optBoolean("outdoor")||task.optString("indoor_alt").trim().isEmpty())
                        throw new IllegalArgumentException("没有可替换的室内项");
                    task.put("outdoor_title",task.getString("title")).put("title",task.getString("indoor_alt")).put("outdoor",false)
                        .put("outdoor_location",task.optString("location","")).put("location","");
                    break;
                default: throw new IllegalArgumentException("不支持该本地操作");
            }
        });
    }
    static void benchmark(JSONObject state,JSONObject row)throws Exception {
        JSONArray rows=state.getJSONArray("benchmark_logs");
        if(rows.length()>=300)rows.remove(0);
        rows.put(row);
    }
    private static void acceptBenchmark(JSONObject state,String id,boolean value)throws Exception {
        JSONObject row=TaskIntelligence.find(state.getJSONArray("benchmark_logs"),"id",id);
        if(row!=null)row.put("accepted",value);
    }
    static synchronized String consent(Context context, boolean accepted) {
        try {
            JSONObject state = StateV2.migrate(load(context));
            StateV2.recordConsent(state, accepted, System.currentTimeMillis(), ZoneId.systemDefault());
            return write(context, state);
        } catch (Exception ignored) { return "记录胶囊选择失败，请重试"; }
    }
    static synchronized List<TaskRules.Task> refreshTasks(Context context, long now) {
        try {
            JSONObject state = StateV2.migrate(load(context));
            if (StateV2.updateChains(state, now) && !write(context, state).isEmpty()) {
                state = StateV2.migrate(load(context));
            }
            List<TaskRules.Task> result=StateV2.tasks(state);
            ZoneId zone=ZoneId.systemDefault();
            try {
                JSONObject urgency=LocalMlEngine.deadlineUrgencies(state,now,zone);
                for(TaskRules.Task task:result){
                    JSONObject assessment=urgency.optJSONObject(task.id);
                    task.critical=assessment!=null&&"critical".equals(assessment.optString("level"));
                }
            } catch (Exception unavailable) {
                // Display the scheduled task even if its optional deadline assessment is unavailable.
            }
            JSONArray rows=state.getJSONArray("tasks");
            if(CampusRules.badWeather(state,now)) for(int i=0;i<result.size();i++){
                TaskRules.Task task=result.get(i);
                if(task.done||task.locked()||task.start<=now) continue;
                int minutes=CampusRules.commute(state,rows.getJSONObject(i),task.start,zone,true);
                task.commuteMinutes=Math.max(task.commuteMinutes,minutes);
            }
            return result;
        } catch (Exception invalid) { return Collections.emptyList(); }
    }
    static String widgetWeather(Context context,long now){
        try{
            JSONObject state=new JSONObject(load(context)),weather=state.optJSONObject("weather_cache");
            if(weather==null||weather.optLong("updated_at")<=0||Math.abs(now-weather.optLong("updated_at"))>6*60*60000L)return "天气待更新";
            return CampusRules.badWeather(state,now)?"🌧 带伞·步行":"宜骑行";
        }catch(Exception ignored){return "天气待更新";}
    }
    private Store() {}
}
