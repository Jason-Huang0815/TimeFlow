package cn.shunshi.personal;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class ActionExecutor {
    private static final long MIN=LocalMlEngine.MIN;
    private static final long LONG_REST=15*MIN, LONG_WORK=90*MIN;
    private static final int MAX_ACTIONS=12;
    private static final DateTimeFormatter STAMP=DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm",Locale.ROOT);
    private static final java.util.regex.Pattern MODEL_STAMP=java.util.regex.Pattern.compile(
        "[0-9]{4}-[0-9]{2}-[0-9]{2}[T ][0-9]{2}:[0-9]{2}(?::[0-5][0-9](?:\\.[0-9]+)?)?");
    static boolean blank(Object value){
        return value==null||value==JSONObject.NULL||value instanceof String&&((String)value).trim().isEmpty();
    }
    static void omitBlank(JSONObject value){
        Iterator<String> keys=value.keys();
        while(keys.hasNext())if(blank(value.opt(keys.next())))keys.remove();
    }
    static void normalizeDate(JSONObject row,String key)throws Exception{
        Object value=row.opt(key);
        if(blank(value)){row.remove(key);return;}
        String stamp=text(row,key,64,true);
        if(!MODEL_STAMP.matcher(stamp).matches())throw bad("日期时间无效 "+key);
        row.put(key,stamp.substring(0,16).replace(' ','T'));
        date(row,key,true);
    }
    private static void cleanSchedule(JSONObject row)throws Exception{
        for(String key:new String[]{"reason","topic_tag","role","indoor_alt","needs_travel","place_type"})row.remove(key);
        for(String key:new String[]{"start","end","deadline"})normalizeDate(row,key);
    }
    static String skill(String type){
        switch(type){
            case "create_task":case "save_quota_goal":case "update_task":case "reschedule":case "set_course_focus":
            case "delete_task":case "cancel_course": return "schedule_ops";
            case "set_energy":case "set_mode":case "emergency":case "block_task":case "set_alarm": return "state_life";
            case "create_review":case "bind_template":case "unbind_template": return "review_study";
            case "refresh_campus_routes":case "delete_campus_place":case "add_campus_place":case "search_poi":case "redeem":case "save_quote":case "save_preference":case "fetch_capsules":case "set_capsule_topics":case "save_slang":case "save_location_alias": return "reward_content";
            default: throw bad("不支持此管家动作");
        }
    }
    private static IllegalArgumentException bad(String text){return new IllegalArgumentException(text);}
    private static void keys(JSONObject value,String allowed){
        Set<String> names=new HashSet<>(java.util.Arrays.asList(allowed.split(" ")));
        for(Iterator<String> i=value.keys();i.hasNext();)if(!names.contains(i.next()))throw bad("动作包含未知参数");
    }
    private static String text(JSONObject value,String key,int max,boolean required){
        Object raw=value.opt(key);
        if(raw==null||raw==JSONObject.NULL){if(required)throw bad("缺少动作参数 "+key);return "";}
        if(!(raw instanceof String)||((String)raw).length()>max||required&&((String)raw).trim().isEmpty())
            throw bad("动作参数无效 "+key);
        return ((String)raw).trim();
    }
    private static int number(JSONObject value,String key,int low,int high,int fallback){
        if(value.isNull(key)&&fallback>=low)return fallback;
        Object raw=value.opt(key);
        if(!(raw instanceof Number))throw bad("动作数字无效 "+key);
        double n=((Number)raw).doubleValue();
        if(n<low||n>high||n!=Math.rint(n))throw bad("动作数字越界 "+key);
        return (int)n;
    }
    private static void bool(JSONObject value,String key){
        if(value.has(key)&&!(value.opt(key) instanceof Boolean))throw bad("动作开关无效 "+key);
    }
    private static LocalDateTime date(JSONObject value,String key,boolean required){
        String stamp=text(value,key,16,required);
        if(stamp.isEmpty())return null;
        try{
            LocalDateTime parsed=LocalDateTime.parse(stamp);
            if(!STAMP.format(parsed).equals(stamp)||parsed.getYear()<1970)throw new IllegalArgumentException();
            return parsed;
        }catch(Exception e){throw bad("日期时间无效 "+key);}
    }
    static long time(JSONObject value,String key,ZoneId zone){
        LocalDateTime d=date(value,key,false);
        if(d==null)return 0;
        if(zone.getRules().getValidOffsets(d).isEmpty())throw bad("该时间在当前时区不存在");
        return d.atZone(zone).toInstant().toEpochMilli();
    }
    private static void range(JSONObject row,boolean required){
        LocalDateTime start=date(row,"start",required),end=date(row,"end",required);
        if(start==null&&end!=null||start!=null&&end!=null&&
            (java.time.Duration.between(start,end).toMinutes()<5||java.time.Duration.between(start,end).toMinutes()>720))
            throw bad("起止时间和时长不匹配");
    }
    private static boolean editsTime(JSONObject params){
        return params.has("start")||params.has("end")||params.has("duration")||params.has("deadline");
    }
    static void validate(JSONArray actions)throws Exception{
        if(actions==null||actions.length()>MAX_ACTIONS)throw bad("每次最多 12 个动作");
        int alarms=0,rss=0;
        for(int i=0;i<actions.length();i++){
            JSONObject action=actions.optJSONObject(i);
            if(action==null)throw bad("动作格式无效");
            keys(action,"type summary params requires default_selected same_day_fixed emergency_slot duration_source");
            bool(action,"default_selected");
            String type=text(action,"type",32,true);
            if(action.has("same_day_fixed")&&(!("create_task".equals(type)||"update_task".equals(type))
                ||!text(action,"same_day_fixed",8,true).matches("active|backfill")))throw bad("当天补记标记无效");
            skill(type);text(action,"summary",180,true);
            JSONObject q=action.optJSONObject("params");
            if(q==null)throw bad("缺少动作参数");
            omitBlank(q);
            switch(type){
                case "create_task":case "update_task":
                    cleanSchedule(q);
                    if(type.equals("update_task"))q.remove("starter_2min");
                    keys(q,type.equals("create_task")?"title kind duration priority start end deadline location note outdoor water_friendly starter_2min":"task_id repeat_id title priority duration start end deadline location note outdoor water_friendly");
                    if(type.equals("create_task")){
                        text(q,"title",100,true);
                        if(!text(q,"kind",5,true).matches("fixed|flex"))throw bad("日程类型无效");
                        if("fixed".equals(q.optString("kind")))date(q,"start",true);
                    }else{
                        boolean single=!text(q,"task_id",150,false).isEmpty(), repeated=!text(q,"repeat_id",150,false).isEmpty();
                        if(single==repeated)throw bad("指定一个日程或一组重复课程");
                        if(repeated)keys(q,"repeat_id title location note");
                        if(q.length()<2)throw bad("缺少要修改的日程字段");
                    }
                    if(q.has("title"))text(q,"title",100,true);
                    text(q,"starter_2min",300,false);
                    number(q,"priority",1,3,2);number(q,"duration",5,720,30);range(q,false);date(q,"deadline",false);
                    text(q,"location",200,false);text(q,"note",1000,false);bool(q,"outdoor");bool(q,"water_friendly");
                    break;
                case "save_quota_goal":
                    normalizeDate(q,"deadline");
                    if(!q.has("duration"))q.put("duration",30);
                    keys(q,"goal_id title total_count duration outdoor weekday_window weekend_window max_per_day deadline avoid_rain");
                    text(q,"goal_id",150,false);text(q,"title",100,true);number(q,"total_count",1,1000,0);
                    number(q,"duration",5,720,0);number(q,"max_per_day",1,10,1);bool(q,"outdoor");bool(q,"avoid_rain");
                    String weekday=text(q,"weekday_window",11,false),weekend=text(q,"weekend_window",11,false);
                    if(!QuotaGoals.window(weekday)||!QuotaGoals.window(weekend)||weekday.isEmpty()&&weekend.isEmpty())throw bad("目标需要有效的允许时段");
                    date(q,"deadline",false);break;
                case "reschedule":
                    cleanSchedule(q);
                    keys(q,"items");
                    JSONArray items=q.optJSONArray("items");
                    if(items==null||items.length()==0||items.length()>20)throw bad("改期列表无效");
                    Set<String> ids=new HashSet<>();
                    for(int k=0;k<items.length();k++){
                        JSONObject row=items.getJSONObject(k);
                        omitBlank(row);
                        cleanSchedule(row);
                        row.remove("starter_2min");
                        keys(row,"task_id start end location note water_friendly");
                        if(!ids.add(text(row,"task_id",150,true)))throw bad("同一待办重复改期");
                        range(row,true);text(row,"location",200,false);text(row,"note",1000,false);bool(row,"water_friendly");
                    }
                    break;
                case "set_course_focus":
                    keys(q,"task_id repeat_id focus_level");
                    if(text(q,"task_id",150,false).isEmpty()==text(q,"repeat_id",150,false).isEmpty())throw bad("指定一节课或一组重复课程");
                    if(!text(q,"focus_level",5,true).matches("water|hard"))throw bad("课程类型无效");
                    break;
                case "delete_task":case "cancel_course":case "bind_template":case "unbind_template":
                    keys(q,"task_id");text(q,"task_id",150,true);break;
                case "set_energy":keys(q,"value");number(q,"value",1,10,0);break;
                case "set_mode":
                    keys(q,"mode");if(!text(q,"mode",6,true).matches("normal|exam|rest"))throw bad("模式无效");break;
                case "emergency":
                    keys(q,"reason task_id");text(q,"reason",100,true);text(q,"task_id",150,false);break;
                case "block_task":
                    keys(q,"task_id minutes");text(q,"task_id",150,true);
                    int minutes=number(q,"minutes",5,60,0);
                    if(minutes!=5&&minutes!=30&&minutes!=60)throw bad("延后只能选下个空档、30 或 60 分钟");
                    break;
                case "set_alarm":
                    keys(q,"hour minute label");number(q,"hour",0,23,-1);number(q,"minute",0,59,-1);text(q,"label",100,false);
                    if(++alarms>1)throw bad("每次确认只可打开一个闹钟");break;
                case "create_review":
                    keys(q,"pieces");
                    JSONArray pieces=q.optJSONArray("pieces");
                    if(pieces==null||pieces.length()!=3)throw bad("复习目标需要三个步骤");
                    Set<String> kinds=new HashSet<>();
                    for(int k=0;k<pieces.length();k++){
                        JSONObject row=pieces.getJSONObject(k);keys(row,"kind title duration starter_2min");
                        omitBlank(row);
                        String kind=text(row,"kind",10,true);
                        if(!kind.matches("concept|quiz|mistakes")||!kinds.add(kind))throw bad("复习步骤重复或无效");
                        text(row,"title",100,true);number(row,"duration",5,60,0);text(row,"starter_2min",300,false);
                    }
                    break;
                case "refresh_campus_routes":keys(q,"");break;
                case "delete_campus_place":keys(q,"name");text(q,"name",180,true);break;
                case "add_campus_place":case "search_poi":
                    keys(q,type.equals("search_poi")?"name keyword":"name");
                    text(q,"name",180,true);text(q,"keyword",180,false);break;
                case "redeem":keys(q,"item_id");text(q,"item_id",150,true);break;
                case "save_quote":keys(q,"text");text(q,"text",300,true);break;
                case "save_preference":keys(q,"text");text(q,"text",80,true);break;
                case "fetch_capsules":keys(q,"");if(++rss>1)throw bad("每次只可抓取一次胶囊");break;
                case "set_capsule_topics":keys(q,"topics");q.put("topics",RssFeeds.topics(q.getJSONArray("topics"),true));break;
                case "save_slang":keys(q,"term meaning");text(q,"term",64,true);text(q,"meaning",200,true);break;
                case "save_location_alias":keys(q,"alias canonical");text(q,"alias",180,true);text(q,"canonical",180,true);break;
                default:throw bad("动作无效");
            }
        }
    }
    static JSONArray apply(JSONObject state,JSONArray actions,long now,ZoneId zone)throws Exception{
        JSONArray effects=new JSONArray();
        JSONObject trial=simulate(state,actions,now,zone,effects);
        for(int i=0;i<actions.length();i++){
            JSONObject action=actions.getJSONObject(i);
            if("update_task".equals(action.getString("type"))&&action.getJSONObject("params").has("location")){
                CampusRules.grow(trial);
                break;
            }
        }
        for(Iterator<String> i=trial.keys();i.hasNext();){String k=i.next();state.put(k,trial.get(k));}
        return effects;
    }
    private static JSONObject simulate(JSONObject state,JSONArray actions,long now,ZoneId zone,JSONArray effects)throws Exception{
        validate(actions);
        if(actions.length()==0)throw bad("请至少选中一个动作");
        JSONObject trial=new JSONObject(state.toString());
        Map<String,SameDayFixed> pastSlots=new HashMap<>();
        Set<String> detailsOnly=new HashSet<>();
        for(int i=0;i<actions.length();i++){
            JSONObject action=actions.getJSONObject(i),q=action.getJSONObject("params");
            applyOne(trial,action.getString("type"),q,now,zone,effects,action.optBoolean("emergency_slot")?"emergency":action.optString("same_day_fixed"),pastSlots,detailsOnly);
            if("create_task".equals(action.optString("type"))&&action.has("duration_source")){
                JSONArray tasks=trial.getJSONArray("tasks");
                tasks.getJSONObject(tasks.length()-1).put("duration_source",action.getString("duration_source"));
            }
        }
        checkBookings(state,trial,now,zone,pastSlots,detailsOnly);
        for(JSONObject row:TaskIntelligence.tasks(trial)){
            row.remove("emergency_checked");
            if(!row.optBoolean("manual_slot")||!QuotaGoals.isSession(row)||!QuotaGoals.movable(row,now))continue;
            JSONObject old=TaskIntelligence.find(state.getJSONArray("tasks"),"id",row.getString("id"));
            if(old!=null&&old.optLong("start")!=row.optLong("start"))QuotaGoals.validateManualSlot(trial,row,zone);
        }
        QuotaGoals.maintain(trial,now,zone);
        return trial;
    }
    private static final class Span {
        final long start,end;
        final JSONObject task;
        final boolean fixed,water;
        Span(long start,long end,JSONObject task){
            this.start=start;this.end=end;this.task=task;
            fixed=task!=null&&"fixed".equals(task.optString("kind"));
            water=task!=null&&(task.optBoolean("water_friendly")||fixed&&"water".equals(task.optString("focus_level")));
        }
        boolean overlaps(long from,long to){return start<to&&end>from;}
        boolean contains(Span other){return start<=other.start&&end>=other.end;}
    }
    private static List<Span> occupied(JSONObject state,long now)throws Exception{
        List<Span> spans=new ArrayList<>();
        for(JSONObject row:TaskIntelligence.tasks(state)){
            if(row.optBoolean("cancelled"))continue;
            long start=row.optLong("start"),end=TaskIntelligence.end(row);
            if(start>0&&end>start&&(end>now-LONG_REST&&TaskIntelligence.open(row)||"fixed".equals(row.optString("kind"))&&end<=now&&end>now-180*MIN))spans.add(new Span(start,end,row));
            long until=row.optLong("protected_until"),from=row.optLong("protected_from",row.optLong("completedAt"));
            if(until>now&&from>0&&from<until)spans.add(new Span(from,until,null));
        }
        return spans;
    }
    private static List<Span> workWindows(JSONObject state,long now,ZoneId zone)throws Exception{
        JSONObject prefs=state.getJSONObject("prefs");
        long until=Instant.ofEpochMilli(now).atZone(zone).plusDays(7).toInstant().toEpochMilli();
        LocalDate day=TaskIntelligence.day(now,zone);
        int from=java.time.LocalTime.parse(prefs.getString("start")).toSecondOfDay()/60;
        int to=java.time.LocalTime.parse(prefs.getString("end")).toSecondOfDay()/60;
        List<Span> windows=new ArrayList<>();
        for(int days=0;days<=7;days++,day=day.plusDays(1)){
            int previous=0;
            for(int[] rest:TaskIntelligence.WINDOWS){
                int start=Math.max(previous,from),end=Math.min(rest[0],to);
                previous=rest[1];
                if(start>=end)continue;
                long a=Math.max(ceilMinute(now),TaskIntelligence.at(day,start,zone));
                long b=Math.min(until,TaskIntelligence.at(day,end,zone));
                if(a+5*MIN<=b)windows.add(new Span(a,b,null));
            }
        }
        return windows;
    }
    private static long ceilMinute(long time){return (time+MIN-1)/MIN*MIN;}
    private static String stamp(long time,ZoneId zone){return STAMP.format(Instant.ofEpochMilli(time).atZone(zone));}
    static JSONArray freeSlots(JSONObject state,long now,ZoneId zone)throws Exception{
        List<Span> busy=occupied(state,now);
        JSONArray result=new JSONArray();
        for(Span window:workWindows(state,now,zone)){
            java.util.TreeMap<Long,int[]> edges=new java.util.TreeMap<>();
            edges.put(window.start,new int[2]);edges.put(window.end,new int[2]);
            for(Span span:busy)if(span.overlaps(window.start,window.end)){
                int type=span.fixed&&span.water?1:0;
                edges.computeIfAbsent(Math.max(span.start,window.start),ignored->new int[2])[type]++;
                edges.computeIfAbsent(Math.min(span.end,window.end),ignored->new int[2])[type]--;
            }
            int hard=0,water=0;
            long previous=window.start;
            for(Map.Entry<Long,int[]> edge:edges.entrySet()){
                if(hard==0&&edge.getKey()-previous>=5*MIN){
                    JSONObject slot=new JSONObject().put("start",stamp(previous,zone)).put("end",stamp(edge.getKey(),zone));
                    if(water>0)slot.put("water_course",true);
                    result.put(slot);
                }
                hard+=edge.getValue()[0];water+=edge.getValue()[1];previous=edge.getKey();
            }
        }
        return result;
    }
    private static boolean sharesWater(Span a,Span b,List<Span> busy){
        if(!a.water||!b.water)return false;
        for(Span course:busy)if(course.fixed&&course.water&&course.contains(a)&&course.contains(b))return true;
        return false;
    }
    private static boolean insideWater(Span slot,List<Span> busy){
        if(slot.fixed||slot.start<=0||slot.end<=slot.start)return false;
        for(Span course:busy)if(course.fixed&&course.water&&course.contains(slot))return true;
        return false;
    }
    private static boolean collision(Span candidate,Span other){
        if(!other.overlaps(candidate.start,candidate.end))return false;
        return !(candidate.water&&other.water&&candidate.fixed!=other.fixed
            &&(candidate.fixed?candidate.contains(other):other.contains(candidate)));
    }
    private static boolean containsWaterWork(Span course,List<Span> busy){
        for(Span span:busy)if(span.task!=null&&!span.fixed&&span.water&&course.contains(span))return true;
        return false;
    }
    private static long travelBlock(Span slot,List<Span> busy,long gap,JSONObject state,long now,ZoneId zone)throws Exception{
        long previous=Long.MIN_VALUE,next=Long.MAX_VALUE,blocked=0;
        for(Span item:busy)if(item.task!=null&&item.task!=slot.task){
            if(item.end<=slot.start)previous=Math.max(previous,item.end);
            if(item.start>=slot.end)next=Math.min(next,item.start);
        }
        for(Span item:busy){
            if(item.task==null||item.task==slot.task)continue;
            boolean before=item.end==previous;
            if(!before&&item.start!=next)continue;
            long from=before?item.end:slot.end,to=before?slot.start:item.start;
            if(to-from>=Math.max(gap,180*MIN))continue;
            long travel=CampusRules.bookingTravel(state,before?item.task:slot.task,before?slot.task:item.task,from,now,zone)*MIN;
            if(travel>0&&to-from<Math.max(gap,travel))blocked=Math.max(blocked,item.end+Math.max(gap,travel));
        }
        return blocked;
    }
    // Return the end of the blocking interval, including the break needed before the next attempt.
    private static long blockedUntil(Span candidate,List<Span> busy,long gap,JSONObject state,long now,ZoneId zone)throws Exception{
        long blocked=travelBlock(candidate,busy,gap,state,now,zone);
        for(Span other:busy){
            if(other.task==candidate.task&&other.task!=null)continue;
            if(collision(candidate,other)){blocked=Math.max(blocked,other.end);continue;}
            if(candidate.fixed||other.task==null)continue;
            if(other.fixed){
                boolean longTask=candidate.end-candidate.start>=LONG_WORK
                    ||other.end<=candidate.start&&other.end-other.start>=LONG_WORK;
                boolean leavingWater=other.water&&containsWaterWork(other,busy)&&other.end<=candidate.start;
                boolean insideWater=candidate.water&&other.water&&other.contains(candidate);
                if(!insideWater&&(longTask||leavingWater)&&candidate.start<other.end+LONG_REST&&candidate.end>other.start-LONG_REST)
                    blocked=Math.max(blocked,other.end+LONG_REST);
                continue;
            }
            long base=sharesWater(candidate,other,busy)?0:gap;
            if(candidate.end-candidate.start>=LONG_WORK||other.end-other.start>=LONG_WORK)base=Math.max(base,LONG_REST);
            if(candidate.start<other.end+base&&candidate.end>other.start-base)
                blocked=Math.max(blocked,other.end+base);
        }
        if(blocked>0||candidate.fixed)return blocked;
        long first=candidate.start,last=candidate.end,work=last-first;
        // Slots are sorted. Walk both ways so a third short slot cannot create a continuous block over 90 minutes.
        for(int i=busy.size()-1;i>=0;i--){
            Span span=busy.get(i);
            if(span.task!=null&&!span.fixed&&span.task!=candidate.task&&span.end<=first&&first-span.end<LONG_REST){
                first=span.start;work+=span.end-span.start;
            }
        }
        long previousEnd=0;
        for(Span span:busy){
            if(span.task!=null&&!span.fixed&&span.task!=candidate.task&&span.end<=candidate.start)
                previousEnd=Math.max(previousEnd,span.end);
            if(span.task!=null&&!span.fixed&&span.task!=candidate.task&&span.start>=last&&span.start-last<LONG_REST){
                last=span.end;work+=span.end-span.start;
            }
        }
        if(work>LONG_WORK&&(first<candidate.start||last>candidate.end))
            return last>candidate.end?last+LONG_REST:previousEnd+LONG_REST;
        return 0;
    }
    private static void sortSpans(List<Span> busy){busy.sort(Comparator.comparingLong(span->span.start));}
    private static void removeBooking(List<Span> busy,JSONObject task){busy.removeIf(span->span.task==task);}
    private static boolean fits(Span slot,List<Span> windows,List<Span> busy,long gap,long now,ZoneId zone,boolean allowEarlierStart,JSONObject state)throws Exception{
        if((!allowEarlierStart&&slot.start<ceilMinute(now))||slot.end>slot.task.optLong("deadline",Long.MAX_VALUE))return false;
        if(!slot.fixed){
            if(TaskIntelligence.errand(slot.task)&&slot.end>TaskIntelligence.at(TaskIntelligence.day(slot.start,zone),1260,zone))return false;
            boolean within=false;
            for(Span window:windows)if(window.contains(slot)){within=true;break;}
            if(!within)return false;
        }
        return blockedUntil(slot,busy,gap,state,now,zone)==0;
    }
    private static final class SlotPolicy {
        final long core,sigma;
        final boolean exam;
        final JSONArray heat;
        SlotPolicy(JSONObject state,Span proposed,long now,ZoneId zone,boolean pinned)throws Exception{
            JSONObject estimate=proposed.fixed||pinned?null:LocalMlEngine.predictTask(state,proposed.task,Math.max(now,proposed.start),zone);
            core=estimate==null?proposed.end-proposed.start:estimate.getInt("mu")*MIN;
            sigma=estimate==null?0:estimate.getInt("sigma")*MIN;
            exam="exam".equals(state.getJSONObject("meta").optString("mode"));
            heat=proposed.fixed?new JSONArray():ResourceContention.heat(state,proposed.task,zone);
        }
        Span at(JSONObject task,long start,List<Span> busy,long gap,ZoneId zone){
            Span slot=new Span(start,start+core,task);
            if(sigma==0)return slot;
            boolean buffer=exam;
            if(!buffer&&(!slot.water||!insideWater(slot,busy)))for(Span anchor:busy)
                if(anchor.fixed&&!anchor.water&&anchor.start>=slot.end&&anchor.start-slot.end<=Math.max(gap,LONG_REST)
                    &&TaskIntelligence.firstBoundary(start,anchor.start,zone)==anchor.start){buffer=true;break;}
            return buffer?new Span(start,start+Math.min(720*MIN,core+sigma),task):slot;
        }
    }
    private static Span nextSlot(JSONObject task,long from,SlotPolicy policy,boolean avoidHeat,List<Span> windows,List<Span> busy,long gap,ZoneId zone,JSONObject state,long now)throws Exception{
        long deadline=task.optLong("deadline",Long.MAX_VALUE);
        boolean errand=TaskIntelligence.errand(task);
        for(Span window:windows){
            long start=Math.max(ceilMinute(from),window.start),limit=Math.min(window.end,deadline);
            if(errand)limit=Math.min(limit,TaskIntelligence.at(TaskIntelligence.day(window.start,zone),1260,zone));
            while(start+policy.core<=limit){
                Span slot=policy.at(task,start,busy,gap,zone);
                long blocked=blockedUntil(slot,busy,gap,state,now,zone);
                if(avoidHeat)blocked=Math.max(blocked,ResourceContention.blockingEnd(policy.heat,slot.start,slot.end,zone));
                if(blocked==0){if(slot.end<=limit)return slot;break;}
                start=ceilMinute(Math.max(start+MIN,blocked));
            }
        }
        return null;
    }
    private static Span previousSlot(JSONObject task,long before,SlotPolicy policy,boolean avoidHeat,List<Span> windows,List<Span> busy,long gap,ZoneId zone,JSONObject state,long now)throws Exception{
        long deadline=task.optLong("deadline",Long.MAX_VALUE);
        boolean errand=TaskIntelligence.errand(task);
        for(int i=windows.size()-1;i>=0;i--){
            Span window=windows.get(i);
            long limit=Math.min(before,Math.min(window.end,deadline));
            if(errand)limit=Math.min(limit,TaskIntelligence.at(TaskIntelligence.day(window.start,zone),1260,zone));
            if(limit-policy.core<window.start)continue;
            // Latest feasible starts are bounded by the window or by a booking edge and its required rest.
            java.util.TreeSet<Long> candidates=new java.util.TreeSet<>(Collections.reverseOrder());
            for(long length:new long[]{policy.core,Math.min(720*MIN,policy.core+policy.sigma)}){
                candidates.add(limit-length);
                for(Span span:busy)if(span.overlaps(window.start-gap,limit+gap)){
                    candidates.add(span.start-length);
                    candidates.add(span.start-gap-length);
                    long travel=CampusRules.bookingTravel(state,task,span.task==null?task:span.task,span.start,now,zone)*MIN;
                    candidates.add(span.start-Math.max(gap,travel)-length);
                    candidates.add(span.start-LONG_REST-length);
                    candidates.add(span.start-Math.max(gap,LONG_REST)-length-MIN);
                    if(span.fixed&&span.water)candidates.add(span.end-length);
                }
                if(avoidHeat){
                    LocalDate day=TaskIntelligence.day(window.start,zone);
                    for(int k=0;k<policy.heat.length();k++){
                        JSONObject bucket=policy.heat.getJSONObject(k);
                        int weekday=bucket.getInt("weekday");
                        if(weekday==0||weekday==day.getDayOfWeek().getValue())
                            candidates.add(TaskIntelligence.at(day,bucket.getInt("hour_bucket")*60,zone)-length);
                    }
                }
            }
            for(long start:candidates){
                start=start/MIN*MIN;
                if(start<window.start||start+policy.core>limit)continue;
                Span slot=policy.at(task,start,busy,gap,zone);
                if(slot.end<=limit&&blockedUntil(slot,busy,gap,state,now,zone)==0
                    &&(!avoidHeat||!ResourceContention.hits(policy.heat,slot.start,slot.end,zone)))return slot;
            }
        }
        return null;
    }
    private static boolean requested(String text,String title){
        String key=title.replaceAll("\\s+","").toLowerCase(Locale.ROOT);
        String input=text.replaceAll("\\s+","").toLowerCase(Locale.ROOT);
        return !key.isEmpty()&&input.contains(key)&&input.matches("(?s).*(优先|先做|先写|安排|排到|排进|排一下|排个|挪到|改到|完成|腾出|排程).*");
    }
    private static List<Span> makeRoom(JSONObject state,Span target,List<Span> busy,List<Span> windows,Set<String> proposed,long gap,long now,ZoneId zone)throws Exception{
        List<Span> displaced=new ArrayList<>();
        for(Span other:busy)if(collision(target,other)){
            JSONObject task=other.task;
            if(task==null||other.fixed||other.start<=now||task.optLong("started_at")>0||QuotaGoals.isSession(task)
                ||proposed.contains(task.optString("id"))||task.optInt("priority",2)>target.task.optInt("priority",2))
                return Collections.emptyList();
            displaced.add(other);
        }
        if(displaced.isEmpty())return displaced;
        List<Span> staged=new ArrayList<>(busy);
        staged.removeAll(displaced);
        if(!fits(target,windows,staged,gap,now,zone,false,state))return Collections.emptyList();
        staged.add(target);sortSpans(staged);
        List<Span> moves=new ArrayList<>();
        for(Span old:displaced){
            SlotPolicy policy=new SlotPolicy(state,old,now,zone,false);
            long from=Math.max(old.end,target.end)+gap;
            Span moved=nextSlot(old.task,from,policy,true,windows,staged,gap,zone,state,now);
            if(moved==null)moved=nextSlot(old.task,from,policy,false,windows,staged,gap,zone,state,now);
            if(moved==null||old.task.optLong("deadline",Long.MAX_VALUE)-moved.end<120*MIN)return Collections.emptyList();
            moves.add(moved);staged.add(moved);sortSpans(staged);
        }
        return moves;
    }
    private static void writeSlot(JSONObject params,Span slot,ZoneId zone)throws Exception{
        params.put("start",stamp(slot.start,zone)).put("end",stamp(slot.end,zone));
    }
    private static String label(Span slot,ZoneId zone){return stamp(slot.start,zone).substring(5).replace('T',' ')+"–"+stamp(slot.end,zone).substring(5).replace('T',' ');}
    private static String limitSummary(String summary){return summary.substring(0,Math.min(180,summary.length()));}
    private static Span proposedSlot(JSONObject action,JSONObject original,ZoneId zone)throws Exception{
        JSONObject params=action.getJSONObject("params");
        JSONObject row=original==null?new JSONObject():new JSONObject(original.toString());
        for(String key:new String[]{"title","kind","duration","priority","location","outdoor","water_friendly"})
            if(params.has(key))row.put(key,params.get(key));
        if(params.has("location")&&original!=null)row.remove("needs_travel");
        long start=params.has("start")?time(params,"start",zone):row.optLong("start");
        long duration=row.optInt("duration",30)*MIN;
        long end=params.has("end")?time(params,"end",zone):start+duration;
        if(original==null)row.put("priority",params.optInt("priority",2));
        if(params.has("deadline"))row.put("deadline",time(params,"deadline",zone));
        if(original!=null&&"fixed".equals(row.optString("kind"))&&params.has("water_friendly")&&!row.optBoolean("water_friendly"))
            row.put("focus_level","hard");
        if(start<=0||end-start<5*MIN||end-start>720*MIN)throw bad("排程时长无效");
        if(params.has("start")&&params.has("end")&&!params.has("duration"))row.put("duration",(end-start)/MIN);
        return new Span(start,end,row);
    }
    private static final String CLOCK_TEXT="(?:[0-9]{1,2}:[0-9]{2}|[0-9一二两三四五六七八九十]{1,3}[点时](?:半|[0-9]{1,2}分?)?)";
    private static final String DATE_TEXT="([0-9]{4}-[0-9]{2}-[0-9]{2}|今天|明天|后天)?";
    private static final String DAY_PART="(凌晨|上午|早上|中午|下午|今晚|晚上|傍晚|夜间)?";
    private static final java.util.regex.Pattern CLOCK_RANGE=java.util.regex.Pattern.compile(
        "(?<![0-9:])"+DATE_TEXT+"(?:T|\\s)*"+DAY_PART+"\\s*("+CLOCK_TEXT+")\\s*(?:到|至|[-~～–—])\\s*"
        +DATE_TEXT+"(?:T|\\s)*"+DAY_PART+"\\s*("+CLOCK_TEXT+")(?![0-9:])");
    private static int clockMinutes(String value){
        if(value.contains(":")){
            String[] parts=value.split(":");
            int hour=Integer.parseInt(parts[0]),minute=Integer.parseInt(parts[1]);
            return hour<24&&minute<60?hour*60+minute:-1;
        }
        String[] parts=value.split("[点时]",2);
        String hours=parts[0];
        int hour=0;
        if(hours.matches("[0-9]+"))hour=Integer.parseInt(hours);
        else {
            String digits="零一二三四五六七八九";
            hours=hours.replace('两','二');
            int tens=hours.indexOf('十');
            if(tens<0)hour=digits.indexOf(hours);
            else hour=(tens==0?1:digits.indexOf(hours.charAt(0)))*10+(tens+1<hours.length()?digits.indexOf(hours.charAt(tens+1)):0);
        }
        String mins=parts[1].replace("分","");
        int minute=mins.isEmpty()?0:"半".equals(mins)?30:Integer.parseInt(mins);
        return hour>=0&&hour<24&&minute<60?hour*60+minute:-1;
    }
    private static boolean clockMatches(String text,String part,int minute){
        int value=clockMinutes(text);
        if(value<0)return false;
        if(part==null)return value==minute;
        if(part.matches("上午|早上|凌晨"))return value<720&&value==minute;
        if("中午".equals(part)){
            if(value>=60&&value<180)value+=720;
            return value>=660&&value<900&&value==minute;
        }
        if(value<720)value+=720;
        return value==minute;
    }
    private static LocalDate rangeDay(String date,String part,LocalDate today){
        if(date==null)return "今晚".equals(part)?today:null;
        if("今天".equals(date))return today;
        if("明天".equals(date))return today.plusDays(1);
        if("后天".equals(date))return today.plusDays(2);
        return LocalDate.parse(date);
    }
    private static boolean explicitRange(String userText,Span slot,long now,ZoneId zone){
        java.util.regex.Matcher ranges=CLOCK_RANGE.matcher(java.text.Normalizer.normalize(userText,java.text.Normalizer.Form.NFKC));
        int start=LocalMlEngine.minute(slot.start,zone),end=LocalMlEngine.minute(slot.end,zone);
        LocalDate today=TaskIntelligence.day(now,zone);
        while(ranges.find()){
            String fromPart=ranges.group(2),toPart=ranges.group(5);
            if(!clockMatches(ranges.group(3),fromPart,start)||!clockMatches(ranges.group(6),toPart==null?fromPart:toPart,end))continue;
            try{
                LocalDate from=rangeDay(ranges.group(1),fromPart,today),to=rangeDay(ranges.group(4),toPart,today);
                if(to==null)to=from;
                if((from==null||from.equals(TaskIntelligence.day(slot.start,zone)))
                    &&(to==null||to.equals(TaskIntelligence.day(slot.end,zone))))return true;
            }catch(java.time.DateTimeException invalid){/* An invalid date is not an explicit match. */}
        }
        return false;
    }
    private static final class SameDayFixed {
        final long start,end;
        final boolean backfill;
        SameDayFixed(JSONObject task,String scope){
            start=task.optLong("start");end=TaskIntelligence.end(task);backfill="backfill".equals(scope);
        }
        boolean allows(Span slot,long now,ZoneId zone){
            return start==slot.start&&end==slot.end&&slot.fixed&&sameDay(slot,now,zone)&&(backfill||end>now);
        }
    }
    private static boolean sameDay(Span slot,long now,ZoneId zone){
        LocalDate today=TaskIntelligence.day(now,zone);
        return slot.start>0&&slot.end>slot.start&&today.equals(TaskIntelligence.day(slot.start,zone))
            &&today.equals(TaskIntelligence.day(slot.end,zone));
    }
    private static List<Span> includePastBookings(List<Span> busy,java.util.Collection<JSONObject> rows,JSONObject original,long now,ZoneId zone){
        long today=TaskIntelligence.at(TaskIntelligence.day(now,zone),0,zone);
        List<Span> result=new ArrayList<>(busy);
        Set<String> booked=new HashSet<>();
        for(Span span:busy)if(span.task!=null)booked.add(span.task.optString("id"));
        for(JSONObject row:rows){
            if(row==original||row.optBoolean("cancelled"))continue;
            long start=row.optLong("start"),end=TaskIntelligence.end(row);
            if("fixed".equals(row.optString("kind"))&&start>=today&&start<now&&end>start&&!booked.contains(row.optString("id")))
                result.add(new Span(start,end,row));
            long until=row.optLong("protected_until"),from=row.optLong("protected_from",row.optLong("completedAt"));
            if(until>today&&until<=now&&from>0&&from<until)result.add(new Span(from,until,null));
        }
        return result;
    }
    private static String pinnedConflict(Span slot,List<Span> windows,List<Span> busy,long now,ZoneId zone,boolean allowEarlierStart){
        if(!allowEarlierStart&&slot.start<ceilMinute(now))return "已过去";
        if(slot.end>slot.task.optLong("deadline",Long.MAX_VALUE))return "超过截止时间";
        for(Span other:busy)if(collision(slot,other)&&other.fixed&&!other.water)return "与硬课冲突";
        for(Span other:busy)if(other.task==null&&collision(slot,other))return "占用受保护时间";
        if(!slot.fixed&&(windows.stream().noneMatch(window->window.contains(slot))
            ||TaskIntelligence.errand(slot.task)&&slot.end>TaskIntelligence.at(TaskIntelligence.day(slot.start,zone),1260,zone)))
            return "超出可用时段或触及休息红线";
        return "与已有安排冲突或休息、通勤间隔不足";
    }
    /** Solve on a snapshot. The confirmed selection is validated again against live state before persisting. */
    static void preflight(JSONObject state,JSONObject proposal,String userText,long now,ZoneId zone)throws Exception{
        JSONArray source=proposal.optJSONArray("actions");
        if(source==null||source.length()==0)return;
        List<Span> busy=occupied(state,now),windows=workWindows(state,now,zone);
        sortSpans(busy);
        Map<String,JSONObject> rows=new HashMap<>();
        for(JSONObject row:TaskIntelligence.tasks(state))rows.put(row.getString("id"),row);
        // Resolve explicit moves of already-booked tasks before new bookings that may need their old time.
        List<JSONObject> ordered=new ArrayList<>(), bookedMoves=new ArrayList<>();
        for(int i=0;i<source.length();i++){
            JSONObject action=source.getJSONObject(i),params=action.getJSONObject("params");
            JSONObject original=rows.get(params.optString("task_id"));
            if("update_task".equals(action.optString("type"))&&params.has("start")&&original!=null&&original.optLong("start")>0)
                bookedMoves.add(action);
            else ordered.add(action);
        }
        ordered.addAll(0,bookedMoves);
        Set<String> proposed=new HashSet<>();
        for(int i=0;i<source.length();i++){
            JSONObject action=source.getJSONObject(i);
            if("update_task".equals(action.optString("type")))proposed.add(action.getJSONObject("params").optString("task_id"));
        }
        long gap=Math.max(10,state.getJSONObject("prefs").optInt("breakMinutes",10))*MIN;
        JSONArray result=new JSONArray();
        List<String> skipped=new ArrayList<>();
        for(int i=0;i<source.length();i++){
            JSONObject action=ordered.get(i),params=action.getJSONObject("params");
            String type=action.getString("type");
            if(!("update_task".equals(type)||"create_task".equals(type))){
                result.put(action);continue;
            }
            if("create_task".equals(type)){
                if(params.has("duration")){action.put("duration_source","explicit");action.put("summary",limitSummary(action.optString("summary")+" · 手填 "+params.getInt("duration")+" 分钟"));}
                else if(!params.has("end")){
                    int learned=LocalMlEngine.familyDuration(state,params.optString("title"));
                    action.put("duration_source",learned>0?"learned":"default");
                    params.put("duration",learned>0?learned:90);
                    action.put("summary",limitSummary(action.optString("summary")+" · "+LocalMlEngine.familyEstimate(state,params.optString("title")).getString("source")+" "+params.getInt("duration")+" 分钟"));
                }
            }
            JSONObject original="update_task".equals(type)?rows.get(params.optString("task_id")):null;
            if(!params.has("start")&&!params.has("end")
                &&!(params.has("duration")&&original!=null&&original.optLong("start")>0)){
                result.put(action);continue;
            }
            String title=params.optString("title",original==null?"日程":original.optString("title","日程"));
            List<Span> staged=new ArrayList<>(busy);
            try{
                if("update_task".equals(type)&&(original==null||!TaskIntelligence.open(original)||original.optBoolean("cancelled")||QuotaGoals.isSession(original)&&!QuotaGoals.movable(original,now)))
                    throw bad("任务已变动或不可改期");
                if(original!=null)removeBooking(staged,original);
                Span requestedSlot=proposedSlot(action,original,zone),slot=requestedSlot;
                boolean inferred=!params.has("water_friendly")&&!slot.water&&insideWater(slot,staged);
                if(inferred)slot=new Span(slot.start,slot.end,slot.task.put("water_friendly",true));
                boolean explicit=params.has("start")&&params.has("end")&&explicitRange(userText,slot,now,zone);
                boolean pinned=slot.fixed||explicit||original!=null&&QuotaGoals.isSession(original);
                boolean keepDuration=pinned;
                String sameDayScope="";
                if(explicit&&slot.fixed&&slot.start<ceilMinute(now)&&sameDay(slot,now,zone)){
                    if(userText.matches("(?s).*(补记|补录|补登).*"))sameDayScope="backfill";
                    else if(slot.end>now)sameDayScope="active";
                }
                SlotPolicy policy=new SlotPolicy(state,slot,now,zone,keepDuration);
                slot=policy.at(slot.task,slot.start,staged,gap,zone);
                List<Span> moves=Collections.emptyList();
                List<Span> originalBusy=sameDayScope.isEmpty()?staged:includePastBookings(staged,rows.values(),original,now,zone);
                boolean canFit=fits(slot,windows,originalBusy,gap,now,zone,!sameDayScope.isEmpty(),state);
                boolean hot=!pinned&&ResourceContention.hits(policy.heat,slot.start,slot.end,zone);
                if(!canFit||hot){
                    if(!canFit&&!hot&&!slot.fixed&&(requested(userText,title)||slot.task.optInt("priority",2)>=3||slot.task.optLong("deadline",Long.MAX_VALUE)-now<=24*60*MIN))
                        moves=makeRoom(state,slot,staged,windows,proposed,gap,now,zone);
                    if(result.length()+source.length()-i+moves.size()>MAX_ACTIONS)moves=Collections.emptyList();
                    if(moves.isEmpty()){
                        Span corrected=null;
                        for(boolean avoidHeat:new boolean[]{true,false}){
                            corrected=nextSlot(slot.task,Math.max(slot.start,now),policy,avoidHeat,windows,staged,gap,zone,state,now);
                            if(corrected==null)corrected=previousSlot(slot.task,slot.start,policy,avoidHeat,windows,staged,gap,zone,state,now);
                            if(corrected!=null)break;
                        }
                        String conflict=pinned&&!canFit?pinnedConflict(requestedSlot,windows,originalBusy,now,zone,!sameDayScope.isEmpty()):null;
                        if(corrected==null&&!slot.fixed&&slot.task.optLong("deadline")>now&&slot.task.optLong("deadline")<=now+7*1440*MIN){
                            long stop=slot.task.getLong("deadline"),length=slot.end-slot.start;
                            for(long at=ceilMinute(now);at+length<=stop;at+=5*MIN){
                                Span alternative=new Span(at,at+length,slot.task);
                                if(TaskIntelligence.firstBoundary(at,at+length,zone)==at+length||
                                    TaskIntelligence.errand(slot.task)&&alternative.end>TaskIntelligence.at(TaskIntelligence.day(at,zone),1260,zone))continue;
                                if(blockedUntil(alternative,staged,gap,state,now,zone)==0){
                                    corrected=alternative;action.put("emergency_slot",true).put("default_selected",false);break;
                                }
                            }
                        }
                        if(corrected==null)throw bad(conflict==null?"截止前或未来 7 天内没有可用时段":
                            "原定 "+label(requestedSlot,zone)+conflict+"，没有可用备选");
                        slot=corrected;
                        if(conflict!=null){
                            action.put("summary",limitSummary("原定 "+label(requestedSlot,zone)+conflict+" · 备选改至 "+label(slot,zone)+" · "+title));
                            action.put("default_selected",false);
                        }else if(!canFit||slot.start!=requestedSlot.start)
                            action.put("summary",limitSummary((canFit?"已避开拥堵时段":"已避开冲突并留出休息")+" · "+label(slot,zone)+" · "+title));
                    }
                }
                if(slot.start==requestedSlot.start&&slot.end!=requestedSlot.end&&canFit)
                    action.put("summary",limitSummary("已按本地预计用时预留 · "+label(slot,zone)+" · "+title));
                if(action.optBoolean("emergency_slot"))action.put("summary",limitSummary("⚠️ 应急紧迫方案 · 占用饭点/休息 · "+label(slot,zone)+" · "+title));
                writeSlot(params,slot,zone);
                if(canFit&&!sameDayScope.isEmpty())action.put("same_day_fixed",sameDayScope);
                if(!keepDuration&&!params.has("duration"))params.put("duration",slot.task.optInt("duration",30));
                if(inferred){
                    if(insideWater(slot,staged))params.put("water_friendly",true);
                    else slot=new Span(slot.start,slot.end,slot.task.put("water_friendly",false));
                }
                int index=result.length();
                result.put(action);
                staged.add(slot);
                if(original!=null&&!action.optBoolean("default_selected",true))
                    for(Span booking:busy)if(booking.task==original)staged.add(booking);
                JSONArray requires=new JSONArray();
                for(Span moved:moves){
                    removeBooking(staged,moved.task);
                    staged.add(moved);
                    JSONObject change=new JSONObject().put("task_id",moved.task.getString("id"));
                    writeSlot(change,moved,zone);
                    change.put("duration",moved.task.getInt("duration"));
                    requires.put(result.length());
                    result.put(new JSONObject().put("type","update_task").put("params",change)
                        .put("summary",limitSummary("为「"+title+"」让路 · "+label(moved,zone)+" · "+moved.task.getString("title"))));
                }
                if(requires.length()>0)result.getJSONObject(index).put("requires",requires);
                sortSpans(staged);
                busy=staged;
            }catch(IllegalArgumentException invalid){skipped.add("「"+title+"」"+invalid.getMessage());}
        }
        if(result.length()>0){
            try{simulate(state,result,now,zone,new JSONArray());}
            catch(IllegalArgumentException|org.json.JSONException invalid){
                result=verifiedGroups(state,result,now,zone,skipped);
            }
        }
        if(result.length()>0)proposal.put("actions",result);else proposal.remove("actions");
        if(!skipped.isEmpty()){
            String reasons=String.join(" / ",skipped);
            if(result.length()==0&&!proposal.has("schedule_draft"))BailianHttp.rejectChatOperations(proposal,reasons);
            else proposal.put("reply",proposal.getString("reply")+"\n（已略过 "+skipped.size()+" 组："+reasons+"。）");
        }
    }
    private static JSONArray verifiedGroups(JSONObject state,JSONArray result,long now,ZoneId zone,List<String> skipped)throws Exception{
        JSONArray safe=new JSONArray();
        for(int i=0;i<result.length();i++){
            JSONObject action=result.getJSONObject(i);
            JSONArray links=action.optJSONArray("requires"),tryGroup=new JSONArray();
            for(int j=0;j<safe.length();j++)tryGroup.put(safe.getJSONObject(j));
            int index=tryGroup.length();
            tryGroup.put(action);
            if(links!=null){
                JSONArray remapped=new JSONArray();
                for(int j=0;j<links.length();j++){
                    remapped.put(tryGroup.length());
                    tryGroup.put(result.getJSONObject(++i));
                }
                tryGroup.getJSONObject(index).put("requires",remapped);
            }
            try{simulate(state,tryGroup,now,zone,new JSONArray());safe=tryGroup;}
            catch(IllegalArgumentException invalid){skipped.add(invalid.getMessage());}
            catch(org.json.JSONException invalid){skipped.add("动作资料已变动，请重新生成");}
        }
        return safe;
    }
    static JSONObject matchingTodo(JSONObject state,JSONObject proposal,ZoneId zone)throws Exception{
        if(!"flex".equals(proposal.optString("kind")))return null;
        long deadline=time(proposal,"deadline",zone);
        String title=LocalMlEngine.canonicalTitle(state,proposal.optString("title"));
        JSONObject best=null;
        double highest=.69;
        for(JSONObject row:TaskIntelligence.tasks(state)){
            if(!"flex".equals(row.optString("kind"))||row.optBoolean("done")||row.optBoolean("cancelled"))continue;
            long due=row.optLong("deadline");
            if((deadline>0)!=(due>0)||Math.abs(due-deadline)>48*60*MIN)continue;
            if(QuotaGoals.isSession(row)||row.optLong("started_at")>0)continue;
            String other=LocalMlEngine.canonicalTitle(state,row.optString("title"));
            if(!LocalMlEngine.markers(title).equals(LocalMlEngine.markers(other)))continue;
            double score=LocalMlEngine.titleSimilarity(title,other);
            if(score>highest){best=row;highest=score;}
        }
        return best;
    }
    static JSONObject resolveDuplicate(JSONObject state,JSONObject action,JSONObject choice,long now,ZoneId zone)throws Exception{
        if(!"create_task".equals(action.optString("type")))return action;
        JSONObject params=action.getJSONObject("params"),existing=matchingTodo(state,params,zone);
        if(existing==null){
            if(choice!=null&&"extend".equals(choice.optString("choice")))throw bad("原待办已改变，请刷新建议");
            return action;
        }
        String id=existing.getString("id");
        if(choice==null||!id.equals(choice.optString("task_id")))throw bad("发现疑似重复待办，请明确选择新建或加时");
        if("new".equals(choice.optString("choice")))return action;
        if(!"extend".equals(choice.optString("choice")))throw bad("重复待办选项无效");
        int added=params.optInt("duration",30),total=existing.optInt("duration",30)+added;
        if(total>720||!TaskIntelligence.open(existing)||QuotaGoals.isSession(existing)
            ||existing.optLong("started_at")>0||existing.optLong("start")>0&&existing.optLong("start")<=now)
            throw bad("原待办已开始、受保护或加时超过 720 分钟");
        return new JSONObject().put("type","update_task").put("summary",limitSummary("为「"+existing.optString("title")+"」加 "+added+" 分钟"))
            .put("params",new JSONObject().put("task_id",id).put("duration",total));
    }
    private static JSONObject task(JSONObject state,String id){
        JSONObject row=TaskIntelligence.find(state.optJSONArray("tasks"),"id",id);
        if(row==null||!TaskIntelligence.open(row)||row.optBoolean("cancelled"))throw bad("对应日程已变动，请重新生成建议");
        return row;
    }
    private static void update(JSONObject row,JSONObject q,long now,ZoneId zone,boolean fresh)throws Exception{
        if(!fresh&&QuotaGoals.isSession(row)){
            if(!QuotaGoals.movable(row,now)||!q.has("start")||time(q,"start",zone)<=now)
                throw bad("只能调整尚未开始的计次预约");
            int minutes=row.getInt("duration");
            if(q.optInt("duration",minutes)!=minutes||q.has("end")&&time(q,"end",zone)-time(q,"start",zone)!=minutes*MIN)
                throw bad("计次预约改期须保留原时长");
            row.put("manual_slot",true);
        }
        for(String key:new String[]{"title","priority","location","note","duration","outdoor","water_friendly"})
            if(q.has(key))row.put(key,q.get(key));
        if(q.has("location")&&!fresh)row.remove("needs_travel");
        if("fixed".equals(row.optString("kind"))&&q.has("water_friendly"))
            row.put("focus_level",row.optBoolean("water_friendly")?"water":"hard");
        if(!fresh&&!editsTime(q))return;
        long start=q.has("start")?time(q,"start",zone):row.optLong("start");
        long end=q.has("end")?time(q,"end",zone):(q.has("start")||q.has("duration")?0:row.optLong("end"));
        if(start>0&&end<=0)end=start+row.getInt("duration")*MIN;
        long deadline=q.has("deadline")?time(q,"deadline",zone):row.optLong("deadline");
        if(start==0&&"fixed".equals(row.optString("kind"))||
            start>0&&(end<=start||end-start<5*MIN||end-start>720*MIN||deadline>0&&end>deadline))
            throw bad("日程时间超出允许范围或截止");
        if(deadline>0&&deadline<=now&&q.has("deadline"))throw bad("截止时间已过去");
        if(q.has("start")&&q.has("end")&&!q.has("duration"))row.put("duration",(end-start)/MIN);
        if(!fresh&&start!=row.optLong("start")){
            for(String key:new String[]{"started_at","start_delay_min","energy_at_start","actual_duration_min","checkout_type",
                "sample_confidence","external_blocked","departure_reminder_at"})row.remove(key);
        }
        row.put("start",start>0?(Object)start:JSONObject.NULL).put("end",end>0?(Object)end:JSONObject.NULL)
            .put("deadline",deadline>0?(Object)deadline:JSONObject.NULL).put("chain_state",start>0?"scheduled":"ready");
    }
    private static void updateSchedule(JSONObject state,JSONObject row,JSONObject params,long now,ZoneId zone,boolean fresh)throws Exception{
        update(row,params,now,zone,fresh);
        if(!"flex".equals(row.optString("kind"))||params.has("water_friendly")||row.optBoolean("water_friendly")
            ||!params.has("start")&&!params.has("end"))return;
        Span planned=new Span(row.optLong("start"),TaskIntelligence.end(row),row);
        if(insideWater(planned,occupied(state,now)))row.put("water_friendly",true);
    }
    static void focus(JSONObject state,String id,String repeat,String focus)throws Exception{
        if(!focus.matches("hard|water"))throw bad("课程类型无效");
        int count=0;
        for(JSONObject row:TaskIntelligence.tasks(state)){
            if(!"fixed".equals(row.optString("kind"))||row.optBoolean("cancelled"))continue;
            if(!id.isEmpty()?!id.equals(row.optString("id")):repeat.isEmpty()||!repeat.equals(row.optString("repeatId")))continue;
            row.put("focus_level",focus).put("water_friendly","water".equals(focus));count++;
        }
        if(count==0)throw bad("未找到可更新的固定课");
    }
    private static void applyOne(JSONObject state,String type,JSONObject q,long now,ZoneId zone,JSONArray effects,
        String scope,Map<String,SameDayFixed> pastSlots,Set<String> detailsOnly)throws Exception{
        JSONObject meta=state.getJSONObject("meta");
        JSONArray rows=state.getJSONArray("tasks");
        String id=q.optString("task_id","");
        switch(type){
            case "create_task":{
                JSONObject task=new JSONObject().put("id",UUID.randomUUID().toString()).put("kind",q.getString("kind"))
                    .put("duration",q.optInt("duration",LocalMlEngine.familyDuration(state,q.optString("title"))>0?LocalMlEngine.familyDuration(state,q.optString("title")):90)).put("priority",q.optInt("priority",2)).put("done",false).put("createdAt",now);
                if(q.has("starter_2min"))task.put("starter_2min",q.getString("starter_2min"));
                updateSchedule(state,task,q,now,zone,true);
                if("emergency".equals(scope))task.put("emergency_checked",true);else if(!scope.isEmpty())pastSlots.put(task.getString("id"),new SameDayFixed(task,scope));
                rows.put(task);break;
            }
            case "update_task":{
                if(q.has("repeat_id")){
                    String repeat=q.getString("repeat_id");
                    int count=0;
                    for(JSONObject row:TaskIntelligence.tasks(state)){
                        if(!"fixed".equals(row.optString("kind"))||!repeat.equals(row.optString("repeatId"))
                            ||row.optBoolean("done")||row.optBoolean("cancelled")||QuotaGoals.isSession(row))continue;
                        update(row,q,now,zone,false);
                        count++;
                    }
                    if(count==0)throw bad("未找到该组未完成的重复课程");
                    break;
                }
                JSONObject row=task(state,id);
                updateSchedule(state,row,q,now,zone,false);
                if(editsTime(q))detailsOnly.remove(id);else if(q.has("water_friendly"))detailsOnly.add(id);
                if("emergency".equals(scope))row.put("emergency_checked",true);else if(!scope.isEmpty())pastSlots.put(id,new SameDayFixed(row,scope));
                break;
            }
            case "reschedule":{
                JSONArray items=q.getJSONArray("items");
                for(int k=0;k<items.length();k++){
                    JSONObject item=items.getJSONObject(k),row=task(state,item.getString("task_id"));
                    updateSchedule(state,row,item,now,zone,false);
                }break;
            }
            case "set_course_focus":focus(state,id,q.optString("repeat_id",""),q.getString("focus_level"));break;
            case "delete_task":{
                JSONObject row=task(state,id);
                if(QuotaGoals.isSession(row)||!row.isNull("chain_id")&&!row.has("template_item")||row.optLong("started_at")>0)
                    throw bad("此任务无法单独删除");
                TopicTemplates.deleted(state,row);
                for(int k=0;k<rows.length();k++)if(rows.optJSONObject(k)==row){rows.remove(k);break;}
                break;
            }
            case "cancel_course":{
                JSONObject row=task(state,id);
                if(!"fixed".equals(row.optString("kind")))throw bad("只有固定课可停课");
                row.put("cancelled",true).put("done",true).put("completedAt",now).put("chain_state","done").put("sample_confidence",0);break;
            }
            case "set_energy":{
                int value=q.getInt("value");
                meta.put("energy",value).put("energy_at",now).put("energy_idle_ms",0);
                LocalMlEngine.energy(state.getJSONObject("ml_state"),value,now,zone);break;
            }
            case "set_mode":meta.put("mode",q.getString("mode"));break;
            case "emergency":TaskIntelligence.recordEmergency(state,id,q.getString("reason"),now,zone);break;
            case "block_task":{
                JSONObject row=task(state,id);
                if(QuotaGoals.isSession(row))throw bad("此计次预约需从目标卡维护");
                ResourceContention.delay(state,row,q.getInt("minutes"),now,zone,UUID.randomUUID().toString());break;
            }
            case "set_alarm":effects.put(new JSONObject(q.toString()).put("type",type));break;
            case "create_review":TaskIntelligence.createReview(state,q,now,zone);break;
            case "bind_template":case "unbind_template":{
                JSONObject core=task(state,id);
                JSONObject template=TaskIntelligence.find(state.getJSONArray("chain_templates"),"topic_tag",core.optString("topic_tag"));
                if(template==null)throw bad("没有可用的配套模板");
                if("bind_template".equals(type)&&template.optBoolean("disabled")){
                    template.put("disabled",false);
                    if(!core.isNull("chain_id")||core.optBoolean("template_answered"))break;
                }
                JSONArray all=new JSONArray(), items=template.getJSONArray("items");
                for(int k=0;k<items.length();k++)if(!items.getJSONObject(k).optBoolean("disabled"))all.put(items.getJSONObject(k).getString("id"));
                if("unbind_template".equals(type))template.put("disabled",true);
                else TopicTemplates.apply(state,core,all,all,false);
                break;
            }
            case "delete_campus_place":LocationRules.deletePlace(state,q.getString("name"));break;
            case "refresh_campus_routes":effects.put(new JSONObject().put("type",type));break;
            case "add_campus_place":case "search_poi":
                LocationRules.registerPlace(state,q,"search_poi".equals(type));break;
            case "redeem":{
                JSONObject item=TaskIntelligence.find(state.getJSONArray("shop_items"),"id",q.getString("item_id"));
                if(item==null||item.getInt("cost")<0||meta.getInt("tokens")<item.getInt("cost"))throw bad("商品不可用或代币不足");
                meta.put("tokens",meta.getInt("tokens")-item.getInt("cost"));break;
            }
            case "save_quote":{
                JSONArray quotes=state.getJSONArray("quotes");
                String quote=q.getString("text").trim();
                for(int k=0;k<quotes.length();k++)if(quote.equals(quotes.optString(k)))return;
                JSONArray updated=new JSONArray().put(quote);
                for(int k=0;k<Math.min(199,quotes.length());k++)updated.put(quotes.get(k));
                state.put("quotes",updated);break;
            }
            case "fetch_capsules":
                StateV2.recordConsent(state,true,now,zone);
                effects.put(new JSONObject().put("type",type));break;
            case "save_slang":{
                JSONArray dict=state.getJSONArray("slang_dict");
                String term=q.getString("term").trim(),meaning=q.getString("meaning").trim();
                JSONObject row=null;
                for(int k=0;k<dict.length();k++)if(term.equalsIgnoreCase(dict.getJSONObject(k).optString("term"))){row=dict.getJSONObject(k);break;}
                if(row==null){
                    if(dict.length()>=200)throw bad("黑话词典已达上限");
                    row=new JSONObject().put("term",term);dict.put(row);
                }
                row.put("meaning",meaning);break;
            }
            case "save_location_alias":LocationRules.bind(state,q.getString("alias"),q.getString("canonical"));break;
            case "set_capsule_topics":state.getJSONObject("capsules").put("topics",q.getJSONArray("topics"));break;
            case "save_preference":{
                JSONArray saved=state.getJSONArray("user_preferences");
                saved.put(q.getString("text").trim());
                state.put("user_preferences",StateV2.preferences(saved));
                break;
            }
            case "save_quota_goal":{
                long deadline=time(q,"deadline",zone);
                if(deadline>0&&deadline<=now)throw bad("计次目标截止时间已过去");
                QuotaGoals.save(state,q,deadline);break;
            }
            default:throw bad("动作无效");
        }
    }
    private static void checkBookings(JSONObject before,JSONObject after,long now,ZoneId zone,Map<String,SameDayFixed> pastSlots,
        Set<String> detailsOnly)throws Exception{
        ArrayList<JSONObject> rows=new ArrayList<>(TaskIntelligence.tasks(after));
        Map<String,JSONObject> previous=new HashMap<>();
        for(JSONObject row:TaskIntelligence.tasks(before))previous.put(row.getString("id"),row);
        List<Span> busy=occupied(after,now);
        sortSpans(busy);
        long gap=Math.max(10,after.getJSONObject("prefs").optInt("breakMinutes",10))*MIN;
        for(JSONObject row:rows){
            long start=row.optLong("start"),end=TaskIntelligence.end(row);
            if(start<=0||row.optBoolean("cancelled")||!TaskIntelligence.open(row))continue;
            JSONObject old=previous.get(row.optString("id"));
            boolean moved=old==null||old.optLong("start")!=start||TaskIntelligence.end(old)!=end;
            if(!moved){
                if(detailsOnly.contains(row.optString("id"))||!old.optBoolean("water_friendly")||row.optBoolean("water_friendly"))continue;
            }
            boolean fixed="fixed".equals(row.optString("kind"));
            Span slot=new Span(start,end,row);
            SameDayFixed allowed=pastSlots.get(row.optString("id"));
            boolean sameDayPast=start<now&&allowed!=null&&allowed.allows(slot,now,zone);
            if(moved&&(start<now-now%MIN&&!sameDayPast||end<=start||!fixed&&(!row.optBoolean("emergency_checked")&&TaskIntelligence.firstBoundary(start,end,zone)<end||
                TaskIntelligence.errand(row)&&end>TaskIntelligence.at(TaskIntelligence.day(start,zone),1260,zone))))
                throw bad("「"+row.getString("title")+"」"+(allowed!=null&&!sameDayPast?"已不在当天进行时段，请重新确认":"超出允许时段"));
            if(!moved&&end<=now)continue;
            if(moved&&(!fixed&&blockedUntil(slot,busy,gap,after,now,zone)!=0||fixed&&travelBlock(slot,busy,gap,after,now,zone)!=0))
                throw bad("「"+row.getString("title")+"」与已有安排冲突或休息间隔不足");
            for(JSONObject other:rows){
                if(other==row)continue;
                long from=other.optLong("start"),to=TaskIntelligence.end(other);
                boolean historicalFixed=sameDayPast&&"fixed".equals(other.optString("kind"))&&other.optBoolean("done");
                if(from>0&&start<to&&end>from&&(TaskIntelligence.open(other)||historicalFixed)&&!other.optBoolean("cancelled")){
                    boolean otherFixed="fixed".equals(other.optString("kind"));
                    if(!moved&&fixed==otherFixed)continue;
                    if(collision(slot,new Span(from,to,other)))throw bad("「"+row.getString("title")+"」与「"+other.getString("title")+"」时间冲突");
                }
                if(moved&&start<other.optLong("protected_until")&&end>other.optLong("protected_from",other.optLong("completedAt")))
                    throw bad("「"+row.getString("title")+"」占用了受保护时间");
            }
        }
    }
    private ActionExecutor(){}
}
