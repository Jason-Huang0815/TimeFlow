package cn.shunshi.personal;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class QuotaGoals {
    private static final long MIN=LocalMlEngine.MIN;
    private static final int LIMIT=60;
    static boolean window(String text){
        return text.isEmpty()||text.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]-(?:(?:[01][0-9]|2[0-3]):[0-5][0-9]|24:00)")
            &&text.substring(0,5).compareTo(text.substring(6))<0;
    }
    private static int minute(String value){return Integer.parseInt(value.substring(0,2))*60+Integer.parseInt(value.substring(3,5));}
    static void save(JSONObject state,JSONObject params,long deadline)throws Exception{
        JSONArray goals=state.getJSONArray("quota_goals");
        String id=params.optString("goal_id","");
        JSONObject goal=id.isEmpty()?null:TaskIntelligence.find(goals,"id",id);
        int total=params.getInt("total_count"),duration=params.getInt("duration"),per=params.optInt("max_per_day",1);
        String weekday=params.optString("weekday_window",""), weekend=params.optString("weekend_window","");
        if(total<1||total>1000||duration<5||duration>720||per<1||per>10||!window(weekday)||!window(weekend)
            ||weekday.isEmpty()&&weekend.isEmpty())throw new IllegalArgumentException("请检查目标次数、时长和允许时段");
        if(goal==null){
            if(!id.isEmpty()||goals.length()>=LIMIT)throw new IllegalArgumentException("找不到计次目标，或目标已达上限");
            goal=new JSONObject().put("id",UUID.randomUUID().toString()).put("completed_count",0);
            goals.put(goal);
        }else if(total<goal.optInt("completed_count"))throw new IllegalArgumentException("总次数不能少于已完成次数");
        goal.put("title",params.getString("title")).put("total_count",total).put("duration",duration)
            .put("outdoor",params.optBoolean("outdoor")).put("weekday_window",weekday).put("weekend_window",weekend)
            .put("max_per_day",per).put("deadline",deadline>0?(Object)deadline:JSONObject.NULL)
            .put("avoid_rain",params.optBoolean("avoid_rain",true));
    }
    static void validate(JSONObject state)throws Exception{
        JSONArray goals=state.getJSONArray("quota_goals");
        if(goals.length()>LIMIT)throw new IllegalArgumentException("计次目标已达上限");
        java.util.Set<String> ids=new java.util.HashSet<>();
        for(int k=0;k<goals.length();k++){
            JSONObject q=goals.getJSONObject(k);
            String id=q.getString("id"), title=q.getString("title"), weekday=q.optString("weekday_window",""),weekend=q.optString("weekend_window","");
            int total=q.getInt("total_count"), done=q.getInt("completed_count"), duration=q.getInt("duration"), days=q.getInt("max_per_day");
            if(id.isEmpty()||id.length()>150||!ids.add(id)||title.trim().isEmpty()||title.length()>100||total<1||total>1000||
                done<0||done>total||duration<5||duration>720||days<1||days>10||!window(weekday)||!window(weekend)||weekday.isEmpty()&&weekend.isEmpty())
                throw new IllegalArgumentException("计次目标数据无效");
            if(!q.isNull("deadline")&&q.getLong("deadline")<=0)throw new IllegalArgumentException("计次目标截止无效");
            JSONObject ledger=q.optJSONObject("daily_counts");
            if(ledger!=null)for(java.util.Iterator<String> i=ledger.keys();i.hasNext();){
                String day=i.next(); LocalDate.parse(day);
                if(ledger.getInt(day)<1||ledger.getInt(day)>1000)throw new IllegalArgumentException("计次日记录无效");
            }
        }
        for(JSONObject task:TaskIntelligence.tasks(state))if(isSession(task)&&!ids.contains(task.optString("quota_goal_id")))
            throw new IllegalArgumentException("计次预约缺少对应目标");
    }
    static boolean isSession(JSONObject task){return !task.isNull("quota_goal_id");}
    static boolean completion(JSONObject task){
        return task.optBoolean("done")&&!task.optBoolean("cancelled")&&task.optString("checkout_type").matches("early|on_time_forgot|overtime");
    }
    static boolean movable(JSONObject task,long now){
        return TaskIntelligence.open(task)&&!task.optBoolean("cancelled")&&task.optLong("started_at")==0&&task.optLong("start")>now;
    }
    static boolean rain(JSONObject state,LocalDate day,long now,ZoneId zone){
        JSONObject weather=state.optJSONObject("weather_cache");
        if(weather==null||weather.optLong("updated_at")<=0||now-weather.optLong("updated_at")>6*60*MIN)return false;
        JSONObject daily=weather.optJSONObject("days");
        return daily!=null&&daily.optBoolean(day.toString())||day.equals(TaskIntelligence.day(now,zone))&&CampusRules.badWeather(state,now);
    }
    private static String hours(JSONObject goal,LocalDate day){
        return goal.optString(day.getDayOfWeek().getValue()>=6?"weekend_window":"weekday_window","");
    }
    static boolean allowed(JSONObject goal,long start,long end,long now,ZoneId zone,JSONObject state){
        if(start<=0||end<=start||goal.optLong("deadline",Long.MAX_VALUE)<end)return false;
        LocalDate day=TaskIntelligence.day(start,zone);
        String hours=hours(goal,day);
        if(hours.isEmpty()||!window(hours)||goal.optBoolean("outdoor")&&goal.optBoolean("avoid_rain",true)&&rain(state,day,now,zone))return false;
        return start>=TaskIntelligence.at(day,minute(hours.substring(0,5)),zone)
            &&end<=TaskIntelligence.at(day,minute(hours.substring(6)),zone)&&TaskIntelligence.firstBoundary(start,end,zone)==end;
    }
    static JSONObject pendingReasons(JSONObject state,long now,ZoneId zone)throws Exception{
        JSONObject reasons=new JSONObject();
        java.util.Set<String> scheduled=new java.util.HashSet<>();
        for(JSONObject task:TaskIntelligence.tasks(state))if(isSession(task)&&!task.optBoolean("done")&&!task.optBoolean("cancelled")&&endAfter(task,now))
            scheduled.add(task.getString("quota_goal_id"));
        JSONArray goals=state.getJSONArray("quota_goals");
        for(int i=0;i<goals.length();i++){
            JSONObject goal=goals.getJSONObject(i);
            String id=goal.getString("id");
            if(goal.getInt("completed_count")<goal.getInt("total_count")&&!scheduled.contains(id))
                reasons.put(id,todayReason(state,goal,now,zone));
        }
        return reasons;
    }
    private static boolean endAfter(JSONObject task,long now){return task.optLong("start")>0&&TaskIntelligence.end(task)>now;}
    private static String todayReason(JSONObject state,JSONObject goal,long now,ZoneId zone)throws Exception{
        LocalDate day=TaskIntelligence.day(now,zone);
        if(goal.optLong("deadline",Long.MAX_VALUE)<=now)return "已过截止时间";
        if(hours(goal,day).isEmpty())return "今天没有允许时段";
        if(goal.optBoolean("outdoor")&&goal.optBoolean("avoid_rain",true)&&rain(state,day,now,zone))return "天气或预报不适合外出";
        Map<LocalDate,Integer> bookings=todayBookings(state,goal,day,zone);
        if(bookings.getOrDefault(day,0)>=goal.getInt("max_per_day"))return "今天已达次数上限";
        return todaySlot(state,goal,bookings,day,now,zone)>0?"等待安排":"今日允许时段已满";
    }
    private static Map<LocalDate,Integer> todayBookings(JSONObject state,JSONObject goal,LocalDate day,ZoneId zone)throws Exception{
        JSONObject ledger=goal.optJSONObject("daily_counts");
        Map<LocalDate,Integer> bookings=new HashMap<>();
        int count=ledger==null?0:ledger.optInt(day.toString());
        for(JSONObject task:TaskIntelligence.tasks(state)){
            long start=task.optLong("start");
            if(start<=0||task.optBoolean("cancelled")||!goal.getString("id").equals(task.optString("quota_goal_id"))
                ||!day.equals(TaskIntelligence.day(start,zone)))continue;
            if(!task.optBoolean("done")||completion(task)&&!task.optBoolean("quota_counted"))count++;
        }
        bookings.put(day,count);
        return bookings;
    }
    static void validateManualSlot(JSONObject state,JSONObject row,ZoneId zone)throws Exception{
        JSONObject goal=TaskIntelligence.find(state.getJSONArray("quota_goals"),"id",row.getString("quota_goal_id"));
        LocalDate day=TaskIntelligence.day(row.getLong("start"),zone);
        if(goal==null||TaskIntelligence.end(row)>goal.optLong("deadline",Long.MAX_VALUE)
            ||todayBookings(state,goal,day,zone).get(day)>goal.getInt("max_per_day"))
            throw new IllegalArgumentException("预约超过目标截止时间或当日次数上限");
    }
    private static long todaySlot(JSONObject state,JSONObject goal,Map<LocalDate,Integer> bookings,LocalDate day,long now,ZoneId zone)throws Exception{
        return findSlot(state,goal,bookings,now,day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),zone);
    }
    static void scheduleToday(JSONObject state,String id,long now,ZoneId zone)throws Exception{
        JSONObject goal=TaskIntelligence.find(state.getJSONArray("quota_goals"),"id",id);
        if(goal==null||goal.getInt("completed_count")>=goal.getInt("total_count"))throw new IllegalArgumentException("此计次目标已结束或不存在");
        for(JSONObject task:TaskIntelligence.tasks(state))if(id.equals(task.optString("quota_goal_id"))&&!task.optBoolean("done")
            &&!task.optBoolean("cancelled")&&endAfter(task,now))throw new IllegalArgumentException("已有下次预约，请查看课表");
        LocalDate day=TaskIntelligence.day(now,zone);
        long start=todaySlot(state,goal,todayBookings(state,goal,day,zone),day,now,zone);
        if(start<=0)throw new IllegalArgumentException(todayReason(state,goal,now,zone)+"，可调整允许时段");
        state.getJSONArray("tasks").put(session(goal,start,now));
    }
    static boolean maintain(JSONObject state,long now,ZoneId zone)throws Exception{
        JSONArray goals=state.getJSONArray("quota_goals"), rows=state.getJSONArray("tasks");
        if(goals.length()==0)return false;
        boolean changed=false;
        long horizon=java.time.Instant.ofEpochMilli(now).atZone(zone).plusDays(7).toInstant().toEpochMilli();
        for(int g=0;g<goals.length();g++){
            JSONObject goal=goals.getJSONObject(g);
            String id=goal.getString("id");
            int progress=goal.getInt("completed_count"),total=goal.getInt("total_count");
            Map<LocalDate,Integer> bookings=new HashMap<>();
            JSONObject ledger=goal.optJSONObject("daily_counts");
            if(ledger==null)ledger=new JSONObject();
            LocalDate today=TaskIntelligence.day(now,zone);
            java.util.Iterator<String> past=ledger.keys();
            while(past.hasNext()){
                String key=past.next();
                LocalDate day=LocalDate.parse(key);
                if(day.isBefore(today.minusDays(1))){past.remove();changed=true;}
                else bookings.put(day,ledger.getInt(key));
            }
            List<JSONObject> upcoming=new ArrayList<>();
            for(int t=0;t<rows.length();t++){
                JSONObject task=rows.getJSONObject(t);
                if(!id.equals(task.optString("quota_goal_id")))continue;
                if(completion(task)){
                    if(!task.optBoolean("quota_counted")){
                        progress=Math.min(total,progress+1);
                        task.put("quota_counted",true);changed=true;
                        long start=task.optLong("start",task.optLong("completedAt",now));
                        LocalDate day=TaskIntelligence.day(start,zone);
                        if(!day.isBefore(today.minusDays(1))){
                            int count=bookings.merge(day,1,Integer::sum);
                            ledger.put(day.toString(),count);
                        }
                    }
                }else if(!task.optBoolean("done"))upcoming.add(task);
            }
            if(progress!=goal.getInt("completed_count"))goal.put("completed_count",progress);
            if(ledger.length()>0||goal.has("daily_counts"))goal.put("daily_counts",ledger);
            upcoming.sort(Comparator.comparingLong(t->t.optLong("start",Long.MAX_VALUE)));
            int target=Math.min(2,total-progress),open=0;
            for(JSONObject task:upcoming){
                long start=task.optLong("start"),end=TaskIntelligence.end(task);
                boolean started=task.optLong("started_at")>0||start>0&&start<=now;
                LocalDate day=TaskIntelligence.day(start,zone);
                int count=bookings.getOrDefault(day,0);
                if(started||open<target&&count<goal.getInt("max_per_day")&&(task.optBoolean("manual_slot")&&end<=goal.optLong("deadline",Long.MAX_VALUE)||end<=horizon&&allowed(goal,start,end,now,zone,state))
                    && (task.has("accumulated_min")||task.optInt("duration")==goal.getInt("duration"))&&available(state,task,start,end)){
                    open++;bookings.merge(day,1,Integer::sum);
                    if(!started&&(!task.optString("title").equals(goal.getString("title"))||task.optBoolean("outdoor")!=goal.optBoolean("outdoor")
                        ||!java.util.Objects.equals(task.opt("deadline"),goal.opt("deadline")))){
                        task.put("title",goal.getString("title")).put("outdoor",goal.optBoolean("outdoor")).put("deadline",goal.opt("deadline"));
                        changed=true;
                    }
                }else{
                    for(int k=rows.length()-1;k>=0;k--)if(rows.getJSONObject(k)==task){rows.remove(k);break;}
                    changed=true;
                }
            }
            while(open<target){
                long start=findSlot(state,goal,bookings,now,horizon,zone);
                if(start<=0)break;
                rows.put(session(goal,start,now));
                bookings.merge(TaskIntelligence.day(start,zone),1,Integer::sum);
                open++;changed=true;
            }
        }
        return changed;
    }
    private static JSONObject session(JSONObject goal,long start,long now)throws Exception{
        int duration=goal.getInt("duration");
        JSONObject task=new JSONObject().put("id",UUID.randomUUID().toString()).put("quota_goal_id",goal.getString("id"))
            .put("title",goal.getString("title")).put("duration",duration).put("kind","flex").put("priority",2)
            .put("outdoor",goal.optBoolean("outdoor")).put("done",false).put("start",start).put("end",start+duration*MIN)
            .put("deadline",goal.opt("deadline")).put("createdAt",now).put("chain_state","scheduled");
        TaskIntelligence.initializeTask(task);
        return task;
    }
    private static long findSlot(JSONObject state,JSONObject goal,Map<LocalDate,Integer> bookings,long now,long horizon,ZoneId zone)throws Exception{
        LocalDate today=TaskIntelligence.day(now,zone);
        long len=Duration.ofMinutes(goal.getInt("duration")).toMillis();
        for(int d=0;d<=7;d++){
            LocalDate day=today.plusDays(d);
            String hours=hours(goal,day);
            if(hours.isEmpty()||bookings.getOrDefault(day,0)>=goal.getInt("max_per_day")||
                goal.optBoolean("outdoor")&&goal.optBoolean("avoid_rain",true)&&rain(state,day,now,zone))continue;
            long from=Math.max(now,TaskIntelligence.at(day,minute(hours.substring(0,5)),zone));
            long until=Math.min(horizon,Math.min(goal.optLong("deadline",Long.MAX_VALUE),
                TaskIntelligence.at(day,minute(hours.substring(6)),zone)));
            List<JSONObject> tasks=TaskIntelligence.tasks(state);
            for(long start=((from+5*MIN-1)/(5*MIN))*5*MIN;start+len<=until;start+=5*MIN)
                if(TaskIntelligence.firstBoundary(start,start+len,zone)==start+len&&available(tasks,null,start,start+len))return start;
        }
        return 0;
    }
    private static boolean available(JSONObject state,JSONObject target,long start,long end)throws Exception{
        return available(TaskIntelligence.tasks(state),target,start,end);
    }
    private static boolean available(List<JSONObject> tasks,JSONObject target,long start,long end){
        for(JSONObject task:tasks){
            if(task==target)continue;
            long from=task.optLong("start"),until=TaskIntelligence.end(task);
            if(!task.optBoolean("cancelled")&&TaskIntelligence.open(task)&&from>0&&start<until&&end>from)return false;
            if(start<task.optLong("protected_until")&&end>task.optLong("protected_from",task.optLong("completedAt")))return false;
        }
        return true;
    }
    private QuotaGoals(){}
}
