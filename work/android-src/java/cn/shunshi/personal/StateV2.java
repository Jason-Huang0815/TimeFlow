package cn.shunshi.personal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** JSON contract shared by the Android store and host-side checks. */
public final class StateV2 {
    static final int MAX_JSON_LENGTH = 3000000;
    private static final String[] COLLECTIONS = {"chains", "slang_dict", "emergency_logs", "shop_items", "quotes", "event_log", "chat_messages","monthly_stats","contention_logs","chain_templates","topic_events","pending_confirmations","quota_goals"};
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT);

    private static void defaultTo(JSONObject object, String key, Object value) throws Exception {
        if (!object.has(key)) object.put(key, value);
    }

    public static JSONObject migrate(String raw) throws Exception {
        if (raw == null || raw.length() > MAX_JSON_LENGTH) throw new IllegalArgumentException("数据过大");
        JSONObject state = new JSONObject(raw);
        JSONObject meta = state.optJSONObject("meta");
        int version = state.optInt("version", meta == null ? 0 : meta.optInt("version"));
        if (version < 1 || version > 3 || (meta != null && meta.has("version") && meta.getInt("version") != version)) {
            throw new IllegalArgumentException("版本不支持");
        }
        state.put("version", 3);
        if (meta == null) {
            meta = new JSONObject();
            state.put("meta", meta);
        }
        meta.put("version", 3);
        defaultTo(meta, "mode", "normal");
        defaultTo(meta, "energy", 7);
        defaultTo(meta, "tokens", 0);
        defaultTo(meta, "streak_days", 0);
        defaultTo(meta, "leave_cards", 2);
        defaultTo(state, "prefs", new JSONObject().put("start", "09:00").put("end", "21:00").put("breakMinutes", 10));
        if (!state.has("shop_items")) {
            state.put("shop_items", new JSONArray()
                .put(shopItem("s1", "🎮", "游戏 30 分钟", 40))
                .put(shopItem("s2", "📺", "追剧 1 集", 60))
                .put(shopItem("s3", "🧋", "奶茶自由", 90))
                .put(shopItem("s4", "😴", "赖床 20 分钟", 30)));
        }
        for (String name : COLLECTIONS) {
            defaultTo(state, name, new JSONArray());
            state.getJSONArray(name);
        }
        boolean aliasUpgrade=!state.has("location_aliases");
        defaultTo(state,"location_aliases",new JSONObject());
        JSONObject aliases=state.getJSONObject("location_aliases");
        java.util.Iterator<String> names=aliases.keys();
        while(names.hasNext())if(LocationRules.roomNumber(names.next()))names.remove();
        state.put("user_preferences",preferences(state.optJSONArray("user_preferences")));
        defaultTo(state, "capsules", new JSONObject());
        JSONObject capsules = state.getJSONObject("capsules");
        capsules.put("topics",RssFeeds.topics(capsules.optJSONArray("topics"),false));
        defaultTo(capsules, "auto_window", JSONObject.NULL);
        defaultTo(capsules, "consent_logs", new JSONArray());
        defaultTo(capsules, "items", new JSONArray());
        capsules.getJSONArray("consent_logs");
        capsules.getJSONArray("items");
        TaskIntelligence.initialize(state);

        JSONArray tasks = state.getJSONArray("tasks");
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject task = tasks.getJSONObject(i);
            long start = task.optLong("start", 0);
            defaultTo(task, "start", JSONObject.NULL);
            defaultTo(task, "end", start > 0 ? start + task.getInt("duration") * TaskRules.MINUTE : JSONObject.NULL);
            defaultTo(task, "note", "");
            defaultTo(task, "repeatId", JSONObject.NULL);
            defaultTo(task, "repeatLabel", JSONObject.NULL);
            defaultTo(task, "location", "");
            defaultTo(task, "commute_min", 0);
            defaultTo(task, "focus_level", JSONObject.NULL);
            defaultTo(task, "water_friendly", false);
            defaultTo(task, "chain_id", JSONObject.NULL);
            defaultTo(task, "chain_step", 0);
            defaultTo(task, "chain_state", task.optBoolean("done") ? "done" : start > 0 ? "scheduled" : "ready");
            defaultTo(task, "starter_2min", "");
            defaultTo(task, "is_early_done", false);
            TaskIntelligence.initializeTask(task);
        }
        JSONObject graph=state.getJSONObject("campus_graph");
        boolean migrateMap=!graph.optBoolean("pair_routes_v2");
        if(migrateMap){
            JSONArray nodes=graph.getJSONArray("nodes"),routes=graph.optJSONArray("routes");
            for(int i=0;i<nodes.length();i++){
                JSONObject node=nodes.getJSONObject(i);
                if(node.has("poi_request")||node.optBoolean("poi_confirmed")&&node.optInt("archived_freq")==0){
                    boolean used=false;
                    for(int j=0;j<tasks.length()&&!used;j++)
                        used=node.optString("id").equals(tasks.getJSONObject(j).optString("campus_node_id"));
                    if(!used)node.put("manual",true);
                }
            }
            for(int i=0;routes!=null&&i<routes.length();i++)CampusRules.estimateRide(routes.getJSONObject(i));
            graph.put("pair_routes_v2",true);
        }
        if(migrateMap||version<3||aliasUpgrade||LocationRules.needsBuildingCleanup(state.getJSONObject("campus_graph")))CampusRules.grow(state);
        return state;
    }

    static JSONArray preferences(JSONArray source)throws Exception{
        JSONArray result=new JSONArray();
        if(source==null)return result;
        java.util.LinkedHashSet<String> recent=new java.util.LinkedHashSet<>();
        for(int i=0;i<source.length();i++){
            Object entry=source.opt(i);
            if(!(entry instanceof String))continue;
            String text=((String)entry).trim();
            if(text.isEmpty()||text.length()>80)continue;
            recent.remove(text);recent.add(text);
        }
        for(String text:recent){
            result.put(text);
            while(result.length()>30||result.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>=2000)result.remove(0);
        }
        return result;
    }

    /** Synthetic competition fixture. Times follow the local calendar and training uses the production learner. */
    static JSONObject competitionDemo(long now, ZoneId zone) throws Exception {
        JSONObject state = migrate("{\"version\":3,\"tasks\":[]}");
        JSONArray tasks = state.getJSONArray("tasks");
        JSONObject model = state.getJSONObject("ml_state");
        java.time.LocalDate today = TaskIntelligence.day(now, zone);
        String[] places = {"南区公寓3栋", "致远教学楼A座", "致远教学楼B座", "综合实验楼"};
        String[] titles = {"概念框架复习", "限时练习", "整理实验笔记", "回顾错题"};
        int[] hours = {9, 10, 14};
        for (int i = 0; i < 25; i++) {
            long start = TaskIntelligence.at(today.minusDays(9 - i / 3), hours[i % 3] * 60, zone);
            int actual = 24 + (i * 7) % 20;
            long tracked = start + i % 4 * TaskRules.MINUTE;
            JSONObject task = demoTask("sample-" + i, titles[i % 4], places[i % 4], 35)
                .put("start", start).put("end", start + 35 * TaskRules.MINUTE).put("started_at", tracked)
                .put("completedAt", tracked + actual * TaskRules.MINUTE).put("actual_duration_min", actual)
                .put("done", true).put("sample_confidence", 1).put("energy_at_start", 5 + i % 5)
                .put("checkout_type", tracked + actual * TaskRules.MINUTE < start + 35 * TaskRules.MINUTE ? "early" : "overtime");
            tasks.put(task);
            LocalMlEngine.learn(model, task, zone);
        }
        JSONObject report = demoTask("report", "整理物理实验报告", places[2], 35)
            .put("start", now).put("end", now + 35 * TaskRules.MINUTE).put("deadline", now + 3 * 60 * TaskRules.MINUTE)
            .put("starter_2min", "翻开记录本，写下实验目的").put("water_friendly", true);
        tasks.put(report);
        JSONObject laundry = demoTask("laundry", "洗衣机洗衣", places[0], 15);
        tasks.put(laundry);
        java.time.LocalDate sunday = today.with(java.time.temporal.TemporalAdjusters.previous(java.time.DayOfWeek.SUNDAY));
        for (int i = 0; i < 2; i++)
            ResourceContention.record(state, laundry, TaskIntelligence.at(sunday.minusWeeks(i), 21 * 60, zone), zone);
        // Two previous experiments establish the same companion through the ordinary co-occurrence rule.
        for (int i = 0; i < 2; i++) {
            long time = TaskIntelligence.at(today.minusDays(8 - i * 6), 15 * 60, zone);
            for (int j = 0; j < 2; j++) {
                JSONObject past = tasks.getJSONObject(i * 18 + j);
                past.put("topic_tag", "物理实验").put("topic_role", j == 0 ? "core" : "post")
                    .put("title", j == 0 ? "物理实验" : "实验报告");
            }
            TopicTemplates.observe(state, time);
        }
        long labStart = TaskIntelligence.at(today.plusDays(1), 14 * 60, zone);
        tasks.put(demoTask("lab", "物理实验", places[3] + " B302", 45).put("kind", "fixed")
            .put("topic_role", "core").put("topic_tag", "物理实验").put("focus_level", "hard")
            .put("start", labStart).put("end", labStart + 45 * TaskRules.MINUTE));
        state.put("weather_cache", CampusRules.forecast(new JSONObject().put("weather_code", 61)
            .put("temperature_2m", 16).put("wind_speed_10m", 9), now));
        QuotaGoals.save(state, new JSONObject().put("title", "校园跑").put("total_count", 10)
            .put("duration", 25).put("outdoor", true).put("weekday_window", "18:00-20:00")
            .put("weekend_window", "00:00-24:00"), 0);
        state.getJSONArray("quota_goals").getJSONObject(0).put("completed_count", 3);
        QuotaGoals.maintain(state, now, zone);
        CampusRules.grow(state);
        JSONObject graph = state.getJSONObject("campus_graph");
        JSONObject route = CampusRules.edge(graph.getJSONArray("edges"), CampusRules.id(places[0]), CampusRules.id(places[1]));
        route.put("peak_factor", 1.45).put("samples", 5);
        LocationRules.ask(state, "alias", "南区3栋", places[0]);
        JSONArray bench = state.getJSONArray("benchmark_logs");
        bench.put(new JSONObject().put("action","plan_local").put("at",now - 60000).put("local_ms",2.4).put("ai_tokens",0).put("accepted",true));
        bench.put(new JSONObject().put("action","plan").put("at",now - 30000).put("local_ms",3.1).put("ai_tokens",286).put("accepted",true));
        state.getJSONArray("monthly_stats").put(new JSONObject().put("month", java.time.YearMonth.from(today).minusMonths(1).toString())
            .put("fixed",4).put("flex",3).put("actual_min",95));
        state.getJSONObject("meta").put("tokens",45).put("energy_at",now);
        return migrate(state.toString());
    }

    private static JSONObject demoTask(String id, String title, String location, int duration) throws Exception {
        return new JSONObject().put("id", "demo-" + id).put("kind", "flex").put("priority", 2)
            .put("done", false).put("title", title).put("location", location).put("duration", duration);
    }

    static List<TaskRules.Task> tasks(JSONObject state) throws Exception {
        JSONArray array = state.getJSONArray("tasks");
        List<TaskRules.Task> result = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);
            TaskRules.Task task = new TaskRules.Task();
            task.id = item.getString("id");
            task.title = item.getString("title");
            task.kind = item.getString("kind");
            task.quota = QuotaGoals.isSession(item);
            task.water = item.optBoolean("water_friendly") || "water".equals(item.optString("focus_level"));
            task.note = item.isNull("note") ? "" : item.getString("note");
            task.location = item.isNull("location") ? "" : item.getString("location");
            task.starter = item.isNull("starter_2min") ? "" : item.getString("starter_2min");
            task.duration = item.getInt("duration");
            task.priority = item.getInt("priority");
            task.done = item.getBoolean("done");
            task.cancelled = item.optBoolean("cancelled");
            task.continued = !item.isNull("continuation_task_id");
            task.start = item.optLong("start", 0);
            task.end = item.optLong("end", 0);
            task.deadline = item.optLong("deadline", 0);
            task.chainId = item.isNull("chain_id") ? "" : item.getString("chain_id");
            task.chainStep = item.optInt("chain_step", 0);
            task.chainState = item.optString("chain_state");
            task.explicitReminderAt = item.optLong("departure_reminder_at",0);
            task.commuteMinutes = item.optInt("commute_min");
            result.add(task);
        }
        return result;
    }

    public static boolean updateChains(JSONObject state, long now) throws Exception {
        JSONArray rows = state.getJSONArray("tasks");
        boolean changed = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject task = rows.getJSONObject(i);
            if (TaskIntelligence.finishFixed(task, now)) {
                task.put("chain_state","done");
                changed = true;
            }
        }
        List<TaskRules.Task> tasks = tasks(state);
        changed |= TaskRules.updateChains(tasks, now);
        for (int i = 0; i < tasks.size(); i++) {
            if (!tasks.get(i).chainState.equals(rows.getJSONObject(i).optString("chain_state"))) {
                rows.getJSONObject(i).put("chain_state", tasks.get(i).chainState);
            }
        }
        JSONArray chains = state.getJSONArray("chains");
        for (int i = 0; i < chains.length(); i++) {
            JSONObject chain = chains.getJSONObject(i);
            JSONArray steps = chain.optJSONArray("steps");
            if (steps == null) continue;
            for (int j = 0; j < steps.length(); j++) {
                JSONObject step = steps.getJSONObject(j);
                boolean found = false, allDone = true, ready = false, scheduled = false;
                for (TaskRules.Task task : tasks) {
                    if (!chain.optString("id").equals(task.chainId) || step.getInt("step") != task.chainStep) continue;
                    found = true;
                    allDone &= task.done;
                    ready |= "ready".equals(task.chainState);
                    scheduled |= "scheduled".equals(task.chainState);
                }
                if (!found) continue;
                String next = allDone ? "done" : scheduled ? "scheduled" : ready ? "ready" : "locked";
                if (!next.equals(step.optString("state"))) {
                    step.put("state", next);
                    changed = true;
                }
            }
        }
        return changed;
    }

    public static void recordConsent(JSONObject state, boolean accepted, long now, ZoneId zone) throws Exception {
        JSONObject capsules = state.getJSONObject("capsules");
        JSONArray logs = capsules.getJSONArray("consent_logs");
        java.time.LocalTime local = Instant.ofEpochMilli(now).atZone(zone).toLocalTime();
        int minute = local.getHour() * 60 + local.getMinute();
        logs.put(new JSONObject().put("at", now).put("accepted", accepted).put("minute_of_day", minute));
        List<Integer> times = new ArrayList<>(3);
        for (int i = 0; i < logs.length() && times.size() < 3; i++) {
            JSONObject entry = logs.optJSONObject(i);
            if (entry != null && entry.optBoolean("accepted") && entry.has("minute_of_day")) times.add(entry.getInt("minute_of_day"));
        }
        if (times.size() == 3) {
            Collections.sort(times);
            java.time.LocalTime median = java.time.LocalTime.ofSecondOfDay(times.get(1) * 60L);
            capsules.put("auto_window", median.format(CLOCK) + "–" + median.plusMinutes(30).format(CLOCK));
        }
    }

    private static JSONObject shopItem(String id, String emoji, String name, int cost) throws Exception {
        return new JSONObject().put("id", id).put("emoji", emoji).put("name", name).put("cost", cost);
    }

    private StateV2() {}
}
