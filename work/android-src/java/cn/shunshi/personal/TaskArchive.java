package cn.shunshi.personal;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

final class TaskArchive {
    static final long AGE=14*24*60*LocalMlEngine.MIN;
    static final int MAX_BYTES=490000;
    private static final String[] LOGS={"event_log","benchmark_logs","review_feedback_logs","micro_rec_logs","emergency_logs","moodLogs","mood_logs"};

    static boolean maintain(JSONObject state,long now,ZoneId zone)throws Exception {
        int before=state.getJSONArray("tasks").length();
        remove(state,null,now,zone);
        boolean changed=before!=state.getJSONArray("tasks").length();
        changed|=trim(state.optJSONArray("chat_messages"),100);
        changed|=trim(state.optJSONArray("contention_logs"),100);
        changed|=trim(state.optJSONArray("topic_events"),150);
        for(String key:LOGS)changed|=trim(state.optJSONArray(key),300);
        JSONObject capsules=state.getJSONObject("capsules");
        changed|=trim(capsules.optJSONArray("consent_logs"),300);
        JSONArray cards=capsules.optJSONArray("items");
        if(cards!=null)while(cards.length()>60){cards.remove(cards.length()-1);changed=true;}
        return changed;
    }
    static String compactJson(JSONObject state)throws Exception {
        String raw=state.toString();
        while(storedBytes(raw)>=MAX_BYTES){
            JSONArray routes=state.getJSONObject("campus_graph").optJSONArray("routes");
            if(routes!=null&&routes.length()>0){
                for(int i=Math.min(8,routes.length());i>0;i--)routes.remove(0);
                raw=state.toString();continue;
            }
            // Keep task, chain, model and aggregate data. Roll old logs first under byte pressure.
            JSONArray largest=state.optJSONArray("chat_messages");
            for(String key:LOGS){
                JSONArray candidates=state.optJSONArray(key);
                if(candidates!=null&&candidates.length()>largest.length())largest=candidates;
            }
            if(largest.length()==0){
                JSONArray cards=state.getJSONObject("capsules").getJSONArray("items");
                if(cards.length()>3){
                    cards.remove(cards.length()-1);
                    raw=state.toString();
                    continue;
                }
            }
            if(largest.length()==0)throw new IllegalArgumentException("本机数据已达 0.5 MB。请先导出备份并清理已完成任务。");
            for(int i=Math.min(20,largest.length());i>0;i--)largest.remove(0);
            raw=state.toString();
        }
        return raw;
    }
    static long storedBytes(String raw){
        long size=raw.getBytes(StandardCharsets.UTF_8).length;
        for(int i=0;i<raw.length();i++){
            char c=raw.charAt(i);
            if(c=='&')size+=4;
            else if(c=='<'||c=='>')size+=3;
        }
        return size;
    }
    static long nextExpiry(JSONObject state)throws Exception {
        Set<String> unfinished=unfinishedChains(state.getJSONArray("tasks"));
        long next=Long.MAX_VALUE;
        for(JSONObject t:TaskIntelligence.tasks(state))if(canAutoArchive(t,unfinished))next=Math.min(next,TaskIntelligence.end(t)+AGE);
        return next;
    }
    // A null selector means scheduled maintenance; an empty selector is a confirmed bulk cleanup.
    static int remove(JSONObject state,String selector,long now,ZoneId zone)throws Exception {
        return remove(state,selector,now,zone,false);
    }
    static int remove(JSONObject state,String selector,long now,ZoneId zone,boolean flexOnly)throws Exception {
        JSONArray tasks=state.getJSONArray("tasks"), kept=new JSONArray(), months=state.getJSONArray("monthly_stats");
        Set<String> unfinished=unfinishedChains(tasks),removedChains=new HashSet<>();
        JSONObject model=state.getJSONObject("ml_state"), archive=model.optJSONObject("duration_archive");
        int removed=0;
        for(int i=0;i<tasks.length();i++){
            JSONObject task=tasks.getJSONObject(i);
            String chainId=task.isNull("chain_id")?"":task.optString("chain_id");
            boolean match=selector==null?canAutoArchive(task,unfinished)&&TaskIntelligence.end(task)+AGE<=now
                :task.optBoolean("done")&&!unfinished.contains(chainId)&&(selector.isEmpty()||selector.equals(task.optString("id")));
            if(!match||flexOnly&&!"flex".equals(task.optString("kind"))){kept.put(task);continue;}
            if(archive==null)archive=LocalMlEngine.defaults();
            archiveWeekly(state,task,now,zone);
            LocalMlEngine.archiveMeasurement(state,task);
            LocalMlEngine.learn(archive,task,zone);
            JSONObject graph=state.optJSONObject("campus_graph");
            String nodeId=task.optString("campus_node_id");
            if(graph!=null&&!nodeId.isEmpty()){
                JSONObject node=TaskIntelligence.find(graph.getJSONArray("nodes"),"id",nodeId);
                if(node!=null)node.put("archived_freq",node.optInt("archived_freq")+1);
            }
            if(!chainId.isEmpty())removedChains.add(chainId);
            long stamp=task.optLong("completedAt",task.optLong("start",now));
            String month=YearMonth.from(Instant.ofEpochMilli(stamp).atZone(zone)).toString();
            JSONObject row=TaskIntelligence.find(months,"month",month);
            if(row==null){row=new JSONObject().put("month",month);months.put(row);}
            String key="fixed".equals(task.optString("kind"))?"fixed":"flex";
            if(!"continued".equals(task.optString("checkout_type")))row.put(key,row.optInt(key)+1);
            if(!task.isNull("actual_duration_min"))row.put("actual_min",row.optLong("actual_min")+Math.round(task.optDouble("actual_duration_min",0)));
            removed++;
        }
        if(removed>0){
            state.put("tasks",kept);
            model.put("duration_archive",archive);
            JSONArray chains=state.getJSONArray("chains");
            for(int i=chains.length()-1;i>=0;i--){
                String id=chains.getJSONObject(i).optString("id");
                if(removedChains.contains(id)&&TaskIntelligence.find(kept,"chain_id",id)==null)chains.remove(i);
            }
            if(months.length()>120){
                JSONObject older=TaskIntelligence.find(months,"month","older");
                if(older==null){older=new JSONObject().put("month","older");months.put(older);}
                while(months.length()>120){
                    int oldest=-1;
                    for(int i=0;i<months.length();i++){
                        JSONObject candidate=months.getJSONObject(i);
                        if(candidate!=older&&(oldest<0||candidate.getString("month").compareTo(months.getJSONObject(oldest).getString("month"))<0))oldest=i;
                    }
                    JSONObject brief=months.getJSONObject(oldest);
                    for(String key:new String[]{"fixed","flex","actual_min"})older.put(key,older.optLong(key)+brief.optLong(key));
                    months.remove(oldest);
                }
            }
        }
        return removed;
    }
    private static void archiveWeekly(JSONObject state,JSONObject task,long now,ZoneId zone)throws Exception{
        java.time.LocalDate monday=TaskIntelligence.day(now,zone).with(java.time.DayOfWeek.MONDAY);
        long at=task.optLong("completedAt");
        if(!"flex".equals(task.optString("kind"))||task.optBoolean("cancelled")||at<=0||at>now||
            TaskIntelligence.day(at,zone).isBefore(monday)||task.optString("checkout_type").matches("continued|split_tail|emergency_paused"))return;
        JSONObject archive=state.optJSONObject("weekly_archive");
        if(archive==null||!monday.toString().equals(archive.optString("week"))){
            archive=new JSONObject().put("week",monday.toString()).put("counts",new JSONObject()).put("recent",new JSONArray());
            state.put("weekly_archive",archive);
        }
        JSONObject counts=archive.getJSONObject("counts");
        String day=String.valueOf(TaskIntelligence.day(at,zone).getDayOfWeek().getValue()-1);
        counts.put(day,counts.optInt(day)+1);
        if(LocalMlEngine.measured(task)){
            JSONArray recent=archive.getJSONArray("recent");
            recent.put(new JSONObject().put("title",task.optString("family_title",task.optString("title"))).put("at",at)
                .put("budget",task.optInt("budget_min",task.optInt("duration"))).put("actual",task.getDouble("actual_duration_min")));
            if(recent.length()>5){
                int oldest=0;
                for(int i=1;i<recent.length();i++)if(recent.getJSONObject(i).getLong("at")<recent.getJSONObject(oldest).getLong("at"))oldest=i;
                recent.remove(oldest);
            }
        }
    }
    private static boolean canAutoArchive(JSONObject t,Set<String> unfinished){
        return t.optBoolean("done")&&("fixed".equals(t.optString("kind"))||QuotaGoals.isSession(t)&&(t.optBoolean("quota_counted")||!QuotaGoals.completion(t)))&&t.optLong("start")>0
            &&!unfinished.contains(t.isNull("chain_id")?"":t.optString("chain_id"));
    }
    private static Set<String> unfinishedChains(JSONArray tasks)throws Exception{
        Set<String> unfinished=new HashSet<>();
        for(int i=0;i<tasks.length();i++){
            JSONObject t=tasks.getJSONObject(i);
            if(!t.optBoolean("done")&&!t.isNull("chain_id")&&!t.getString("chain_id").isEmpty())unfinished.add(t.getString("chain_id"));
        }
        return unfinished;
    }
    private static boolean trim(JSONArray rows,int limit){
        if(rows==null||rows.length()<=limit)return false;
        while(rows.length()>limit)rows.remove(0);
        return true;
    }
    private TaskArchive(){}
}
