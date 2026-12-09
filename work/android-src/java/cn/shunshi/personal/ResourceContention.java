package cn.shunshi.personal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

final class ResourceContention {
    static String tag(JSONObject task){
        String title=task.optString("title");
        for(String keyword:new String[]{"打印","洗衣","快递","寄件","自习室","健身房","实验室"})
            if(title.contains(keyword))return keyword;
        String raw=task.isNull("topic_tag")?title:task.optString("topic_tag");
        return raw.trim().substring(0,Math.min(64,raw.trim().length()));
    }
    static void record(JSONObject state,JSONObject task,long now,ZoneId zone)throws Exception{
        JSONArray logs=state.getJSONArray("contention_logs");
        ZonedDateTime at=Instant.ofEpochMilli(now).atZone(zone);
        logs.put(new JSONObject().put("topic_tag",tag(task)).put("weekday",at.getDayOfWeek().getValue())
            .put("hour_bucket",at.getHour()).put("ts",now));
        while(logs.length()>100)logs.remove(0);
    }
    static JSONArray heat(JSONObject state,JSONObject task,ZoneId zone)throws Exception{
        JSONArray logs=state.optJSONArray("contention_logs"), result=new JSONArray();
        if(logs==null)return result;
        Map<Integer,Set<Long>> hours=new TreeMap<>();
        String topic=tag(task);
        for(int i=0;i<logs.length();i++){
            JSONObject e=logs.optJSONObject(i);
            if(e==null||!topic.equals(e.optString("topic_tag")))continue;
            hours.computeIfAbsent(e.getInt("hour_bucket"),unused->new HashSet<>())
                .add(TaskIntelligence.day(e.getLong("ts"),zone).toEpochDay());
        }
        for(Map.Entry<Integer,Set<Long>> item:hours.entrySet()){
            int[] counts=new int[8];int weekdays=0;
            for(long day:item.getValue()){
                int weekday=java.time.LocalDate.ofEpochDay(day).getDayOfWeek().getValue();
                if(counts[weekday]++==0)weekdays++;
            }
            if(item.getValue().size()>=3&&weekdays>=2)result.put(bucket(0,item.getKey()));
            else for(int i=1;i<=7;i++)if(counts[i]>=2)result.put(bucket(i,item.getKey()));
        }
        return result;
    }
    private static JSONObject bucket(int weekday,int hour)throws Exception{
        return new JSONObject().put("weekday",weekday).put("hour_bucket",hour);
    }
    static boolean hits(JSONArray heat,long from,long until,ZoneId zone)throws Exception{
        return blockingEnd(heat,from,until,zone)>0;
    }
    static long blockingEnd(JSONArray heat,long from,long until,ZoneId zone)throws Exception{
        if(heat.length()==0)return 0;
        java.time.LocalDate day=TaskIntelligence.day(from,zone);
        int weekday=day.getDayOfWeek().getValue();
        long blocked=0;
        for(int i=0;i<heat.length();i++){
            JSONObject b=heat.getJSONObject(i);int when=b.getInt("weekday"),hour=b.getInt("hour_bucket");
            if(when!=0&&when!=weekday)continue;
            long start=TaskIntelligence.at(day,hour*60,zone), end=TaskIntelligence.at(day,(hour+1)*60,zone);
            if(from<end&&until>start)blocked=Math.max(blocked,end);
        }
        return blocked;
    }
    static void delay(JSONObject state,JSONObject task,int minutes,long now,ZoneId zone,String actionId)throws Exception{
        if(!"flex".equals(task.optString("kind"))||!TaskIntelligence.open(task)||!(minutes==5||minutes==30||minutes==60))
            throw new IllegalArgumentException("此任务不能受阻重排");
        if(!actionId.matches("[A-Za-z0-9-]{1,80}"))throw new IllegalArgumentException("请重新打开受阻操作");
        if(actionId.equals(task.optString("blocked_action_id")))return;
        record(state,task,now,zone);
        long start=task.optLong("start");
        JSONArray rejected=new JSONArray();
        if(start>0)rejected.put(new JSONArray().put(start).put(TaskIntelligence.end(task)));
        task.put("external_blocked",true).put("blocked_action_id",actionId).put("sample_confidence",0).put("started_at",JSONObject.NULL)
            .remove("start_delay_min");
        TaskIntelligence.place(state,task,Math.max(now+minutes*LocalMlEngine.MIN,task.optLong("review_earliest")),zone,
            !task.isNull("review_kind"),start,rejected);
        long slot=Math.min(now+minutes*LocalMlEngine.MIN,task.optLong("start",Long.MAX_VALUE));
        task.put("protected_from",now).put("protected_until",slot).remove("blocked_extra");
    }
    static JSONObject shortTask(JSONObject state,JSONObject source,long now)throws Exception{
        return shortTask(state,source,now,ZoneId.systemDefault());
    }
    static JSONObject shortTask(JSONObject state,JSONObject source,long now,ZoneId zone)throws Exception{
        if(source==null||!source.optBoolean("external_blocked")||source.optBoolean("blocked_extra"))return null;
        long until=source.optLong("protected_until");
        List<JSONObject> tasks=TaskIntelligence.tasks(state);
        for(JSONObject row:tasks){
            if(row==source)continue;
            long from=row.optLong("start"),to=TaskIntelligence.end(row);
            if(TaskIntelligence.open(row)&&from>0&&to>now)until=Math.min(until,Math.max(from,now));
            long protectedUntil=row.optLong("protected_until");
            if(protectedUntil>now)until=Math.min(until,Math.max(now,row.optLong("protected_from",row.optLong("completedAt"))));
        }
        for(JSONObject row:tasks){
            int duration=row.optInt("duration");
            if(row!=source&&"flex".equals(row.optString("kind"))&&TaskIntelligence.open(row)&&row.optLong("start")<=0
                &&row.optLong("started_at")<=0&&row.optLong("review_earliest")<=now&&duration>=5&&duration<=10
                &&now+duration*LocalMlEngine.MIN<=Math.min(until,row.optLong("deadline",Long.MAX_VALUE))
                &&TaskIntelligence.firstBoundary(now,now+duration*LocalMlEngine.MIN,zone)==now+duration*LocalMlEngine.MIN
                &&!TaskIntelligence.errand(row))return row;
        }
        return null;
    }
    static void takeShort(JSONObject state,JSONObject source,String id,long now)throws Exception{
        JSONObject task=shortTask(state,source,now);
        if(task==null||!id.equals(task.optString("id")))throw new IllegalArgumentException("空档已有变化，继续休息即可");
        long end=now+task.getInt("duration")*LocalMlEngine.MIN;
        task.put("start",now).put("end",end).put("chain_state","scheduled");
        source.put("protected_from",end).put("blocked_extra",true);
    }
    private ResourceContention(){}
}
