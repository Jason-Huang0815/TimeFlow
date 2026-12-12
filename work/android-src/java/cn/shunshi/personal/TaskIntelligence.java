package cn.shunshi.personal;

import static cn.shunshi.personal.LocalMlEngine.MIN;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

public final class TaskIntelligence {
    static final int[][] WINDOWS={{0,450},{690,780},{1050,1140},{1380,1440}};
    private static final int[] REVIEW_DAYS={1,2,4,7};
    private static void defaultValue(JSONObject o,String key,Object value)throws Exception { if(!o.has(key))o.put(key,value); }
    private static void defaults(JSONObject state,String key,JSONObject defaults)throws Exception {
        if(!state.has(key)){state.put(key,defaults);return;}
        JSONObject stored=state.getJSONObject(key);
        java.util.Iterator<String> fields=defaults.keys();
        while(fields.hasNext()){String field=fields.next();defaultValue(stored,field,defaults.get(field));}
    }
    static void initialize(JSONObject state)throws Exception {
        defaults(state,"ml_state",LocalMlEngine.defaults());
        JSONObject ml=state.getJSONObject("ml_state");
        ml.put("manual_slot_prefs",LocalMlEngine.manualSlotPrefs(ml));
        defaults(state,"campus_graph",new JSONObject().put("school_prefix","").put("lat",JSONObject.NULL)
            .put("lon",JSONObject.NULL).put("nodes",new JSONArray()).put("edges",new JSONArray()));
        defaults(state,"weather_cache",new JSONObject().put("updated_at",0).put("condition","clear")
            .put("temp_c",JSONObject.NULL).put("mode","sunny_ebike").put("advice",""));
        for(String name:new String[]{"micro_rec_logs","review_feedback_logs","benchmark_logs"}) defaultValue(state,name,new JSONArray());
    }
    private static final class TimelineChange {
        final JSONObject task;
        final long from, until, oldFrom, oldUntil;
        boolean water;
        TimelineChange(JSONObject task,long from,long until){
            this.task=task;this.from=from;this.until=until;
            oldFrom=task.optLong("start");oldUntil=oldFrom>0?end(task):0;
        }
    }
    static void applyTimeline(JSONObject state,JSONObject input,long now,ZoneId zone)throws Exception{
        LocalDate today=day(now,zone);
        if(!today.toString().equals(input.optString("date")))throw new IllegalArgumentException("日期已变化，请重新打开今日时间轴");
        JSONArray moves=input.getJSONArray("schedule_assignments"), removed=input.getJSONArray("unplaced_ids");
        JSONObject expected=input.getJSONObject("expected");
        JSONArray signals=input.optJSONArray("preference_signals");
        if(moves.length()+removed.length()>400||signals==null||signals.length()>400)throw new IllegalArgumentException("时间轴变更无效");
        java.util.Map<String,JSONObject> rows=new java.util.HashMap<>();
        for(JSONObject row:tasks(state))rows.put(row.getString("id"),row);
        java.util.Map<String,TimelineChange> changes=new java.util.LinkedHashMap<>();
        for(int i=0;i<moves.length()+removed.length();i++){
            JSONObject move=i<moves.length()?moves.getJSONObject(i):null;
            String id=move==null?removed.getString(i-moves.length()):move.getString("id");
            JSONObject row=rows.get(id), base=expected.optJSONObject(id);
            if(changes.containsKey(id)||row==null||base==null||!open(row)||row.optBoolean("cancelled")
                ||!"flex".equals(row.optString("kind"))||QuotaGoals.isSession(row)||row.optLong("started_at")>0)
                throw new IllegalArgumentException("有任务已变更或不可移动，请重新打开时间轴");
            long old=row.optLong("start"),len=old>0?end(row)-old:row.getInt("duration")*MIN;
            if(old!=base.optLong("start",-1)||len!=base.optLong("length",-1)
                ||old>0&&(old<=now||!day(old,zone).equals(today))||move==null&&old<=0)
                throw new IllegalArgumentException("原预约已变化或开始，请重新打开时间轴");
            long from=move==null?0:move.getLong("start"),until=move==null?0:move.getLong("end");
            if(move!=null&&(from<now||from%MIN!=0||until-from!=len||len<5*MIN||len>720*MIN
                ||!day(from,zone).equals(today)||until>at(today.plusDays(1),0,zone)
                ||until>row.optLong("deadline",Long.MAX_VALUE)))
                throw new IllegalArgumentException("「"+row.optString("title")+"」时段无效、跨日或超过截止时间");
            changes.put(id,new TimelineChange(row,from,until));
        }
        java.util.Set<String> gestures=new java.util.HashSet<>();
        for(int i=0;i<signals.length();i++){
            JSONObject signal=signals.getJSONObject(i);
            String id=signal.getString("id"), kind=signal.getString("kind");
            if(!changes.containsKey(id)||!gestures.add(id)||!kind.matches("tap|drag|move|swap|unplace")
                ||"unplace".equals(kind)!=(changes.get(id).from==0))
                throw new IllegalArgumentException("时间轴偏好信号无效");
        }
        for(TimelineChange change:changes.values())if(change.from>0){
            long prevEnd=Long.MIN_VALUE,nextStart=Long.MAX_VALUE;
            for(JSONObject row:rows.values()){
                if(row==change.task||row.optBoolean("cancelled")||row.optBoolean("done")&&!"fixed".equals(row.optString("kind")))continue;
                TimelineChange other=changes.get(row.getString("id"));
                long from=other==null?row.optLong("start"):other.from,until=other==null?end(row):other.until;
                if(from<=0)continue;
                if(until<=change.from)prevEnd=Math.max(prevEnd,until);
                if(from>=change.until)nextStart=Math.min(nextStart,from);
            }
            for(JSONObject row:rows.values()){
                if(change.task==row||row.optBoolean("cancelled"))continue;
                long protection=row.optLong("protected_from",row.optLong("completedAt"));
                if(protection>0&&overlaps(change.from,change.until,protection,row.optLong("protected_until")))
                    throw new IllegalArgumentException("时间轴与已保护的休息时间重叠");
                boolean fixed="fixed".equals(row.optString("kind"));
                if(!fixed&&row.optBoolean("done"))continue;
                TimelineChange other=changes.get(row.getString("id"));
                long from=other==null?row.optLong("start"):other.from,until=other==null?end(row):other.until;
                if(from<=0)continue;
                boolean before=until==prevEnd;
                if(before||from==nextStart){
                    long depart=before?until:change.until,arrive=before?change.from:from;
                    if(arrive-depart<180*MIN && arrive-depart<MIN*CampusRules.bookingTravel(state,
                        before?row:change.task,before?change.task:row,depart,now,zone))
                        throw new IllegalArgumentException("与「"+row.optString("title")+"」之间的跨楼通勤时间不足");
                }
                if(!overlaps(change.from,change.until,from,until))continue;
                boolean water=fixed&&(row.optBoolean("water_friendly")||"water".equals(row.optString("focus_level")));
                if(water&&from<=change.from&&until>=change.until)change.water=true;
                else throw new IllegalArgumentException("与「"+row.optString("title")+"」冲突，请重新调整");
            }
        }
        if(changes.isEmpty())return;
        JSONObject model=state.getJSONObject("ml_state");
        int[] votes=new int[4];
        List<String> summary=new ArrayList<>();
        int placed=0,pooled=0;
        for(java.util.Map.Entry<String,TimelineChange> item:changes.entrySet()){
            TimelineChange change=item.getValue();
            JSONObject task=change.task;
            if(change.oldFrom==change.from&&change.oldUntil==change.until)continue;
            if(gestures.contains(item.getKey())){
                if(change.oldFrom>0){
                    votes[LocalMlEngine.manualPeriod(change.oldFrom,zone)]--;
                    for(JSONObject row:rows.values())if("fixed".equals(row.optString("kind"))&&!row.optBoolean("cancelled")
                        &&(row.optBoolean("water_friendly")||"water".equals(row.optString("focus_level")))
                        &&row.optLong("start")>0&&row.optLong("start")<=change.oldFrom&&end(row)>=change.oldUntil){votes[3]--;break;}
                }
                if(change.from>0){votes[LocalMlEngine.manualPeriod(change.from,zone)]++;if(change.water)votes[3]++;}
            }
            task.put("start",change.from>0?(Object)change.from:JSONObject.NULL).put("end",change.from>0?(Object)change.until:JSONObject.NULL)
                .put("chain_state",change.from>0?"scheduled":"ready");
            task.remove("departure_reminder_at");
            if(change.from>0){
                placed++;
                if(change.water)task.put("water_friendly",true);
                if(summary.size()<6)summary.add(task.optString("title")+" "+clockText(change.from,zone)+"–"+clockText(change.until,zone));
            }else{
                pooled++;
                task.remove("planned_core_min");
                task.remove("planning_buffer_min");
            }
        }
        if(placed+pooled==0)return;
        LocalMlEngine.learnManualSlots(model,votes);
        String text="已手动更新今日时间轴：已排 "+placed+" 项"+(summary.isEmpty()?"":"（"+String.join("；",summary)+(placed>summary.size()?"…":"")+"）")
            +"，退回待办 "+pooled+" 项，其余空档可由 AI 安排。";
        if(text.length()>396)text=text.substring(0,Character.isHighSurrogate(text.charAt(394))?394:395)+"…";
        state.getJSONArray("chat_messages").put(new JSONObject().put("id",UUID.randomUUID().toString())
            .put("role","ai").put("type","timeline_receipt").put("text",text).put("at",now));
    }
    private static String clockText(long millis,ZoneId zone){
        return Instant.ofEpochMilli(millis).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
    }
    static void initializeTask(JSONObject task)throws Exception {
        for(String key:new String[]{"started_at","actual_duration_min","checkout_type","energy_at_start","est_commute_min",
            "actual_commute_min","review_kind","parent_task_id"}) defaultValue(task,key,JSONObject.NULL);
        defaultValue(task,"prev_course_focus","none");
        defaultValue(task,"weather_mode","sunny_ebike");
        defaultValue(task,"is_peak",false);
        defaultValue(task,"outdoor",false);
        defaultValue(task,"indoor_alt","");
        defaultValue(task,"ebbinghaus_stage",0);
    }
    static JSONObject find(JSONArray rows,String key,String value) {
        for(int i=0;i<rows.length();i++) {
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&value.equals(row.optString(key))) return row;
        }
        return null;
    }
    static List<JSONObject> tasks(JSONObject state) throws Exception {
        JSONArray rows=state.getJSONArray("tasks");
        List<JSONObject> result=new ArrayList<>(rows.length());
        for(int i=0;i<rows.length();i++) result.add(rows.getJSONObject(i));
        return result;
    }
    static long end(JSONObject t) { return t.optLong("end", t.optLong("start")+t.optInt("duration")*MIN); }
    static boolean open(JSONObject task) {return !task.optBoolean("done")&&!"locked".equals(task.optString("chain_state"));}
    static boolean ended(JSONObject task,long now) {return TaskRules.ended(task.optLong("start"),end(task),now);}
    static boolean errand(JSONObject task){
        if("flex".equals(task.optString("kind"))&&(task.isNull("location")||task.optString("location").trim().isEmpty()))return false;
        if(!task.isNull("needs_travel"))return task.optBoolean("needs_travel")||task.optBoolean("outdoor");
        String location=task.isNull("location")?"":task.optString("location").trim();
        String title=task.optString("title");
        return task.optBoolean("outdoor")||title.matches(".*(打印|取快递|拿快递|寄件|买东西|采购|行政楼|校外|跑腿).*")
            ||!location.isEmpty()&&!location.matches("(?i).*(寝室|宿舍|家里|房间|线上|在线|居家|online).*");
    }
    public static boolean due(JSONObject task,long now) {return "flex".equals(task.optString("kind"))&&open(task)&&ended(task,now);}
    static boolean finishFixed(JSONObject task,long now)throws Exception{
        if(!"fixed".equals(task.optString("kind"))||task.optBoolean("done")||!ended(task,now))return false;
        task.put("done",true).put("completedAt",end(task)).put("checkout_type","fixed_auto_done")
            .put("actual_duration_min",JSONObject.NULL).put("is_early_done",false).put("sample_confidence",0);
        return true;
    }
    static LocalDate day(long time,ZoneId zone) {return Instant.ofEpochMilli(time).atZone(zone).toLocalDate();}
    static long at(LocalDate date,int minute,ZoneId zone) {return date.plusDays(minute/1440).atTime(java.time.LocalTime.of(minute%1440/60,minute%60)).atZone(zone).toInstant().toEpochMilli();}
    static long firstBoundary(long start,long end,ZoneId zone) {
        LocalDate date=day(start,zone);
        for(int d=0;d<=1;d++) for(int[] window:WINDOWS) {
            long from=at(date.plusDays(d),window[0],zone),until=at(date.plusDays(d),window[1],zone);
            if(start>=from&&start<until) return start;
            if(from>start&&from<end) return from;
        }
        return end;
    }
    static JSONObject previousCourse(JSONObject state,long time) throws Exception {
        JSONObject previous=null;
        for(JSONObject t:tasks(state)) if("fixed".equals(t.optString("kind"))&&!t.optBoolean("cancelled")&&t.optLong("start")>0&&end(t)<=time
            && time-end(t)<=6*60*MIN&&(previous==null||end(t)>end(previous))) previous=t;
        return previous;
    }
    static String previousFocus(JSONObject previous) {
        String focus=previous==null?"none":previous.optString("focus_level");
        return "hard".equals(focus)||"water".equals(focus)?focus:"none";
    }
    static void start(JSONObject state,JSONObject task,long now,ZoneId zone) throws Exception {
        if(!"flex".equals(task.optString("kind"))||!open(task)||task.optLong("started_at")>0||ended(task,now))
            throw new IllegalArgumentException("当前任务无法开始做");
        if(QuotaGoals.isSession(task)&&task.optLong("start")>now)throw new IllegalArgumentException("到目标预约时间后再开始");
        int energy=state.getJSONObject("meta").getInt("energy");
        JSONObject previous=previousCourse(state,now);
        task.remove("external_blocked");
        task.put("started_at",now).put("energy_at_start",energy).put("prev_course_focus",previousFocus(previous))
            .put("start_delay_min",task.optLong("start")>0?(Object)(Math.max(0,now-task.optLong("start"))/(double)MIN):JSONObject.NULL)
            .put("weather_mode",CampusRules.mode(state,now)).put("is_peak",LocalMlEngine.peak(now,zone))
            .put("est_commute_min",CampusRules.commute(state, task, now, zone));
    }
    static void pauseWork(JSONObject state,JSONObject task,String choice,long now,ZoneId zone)throws Exception{
        if(task==null||!open(task)||task.optBoolean("cancelled")||!"flex".equals(task.optString("kind"))
            ||"locked".equals(task.optString("chain_state"))||due(task,now))throw new IllegalArgumentException("任务已变化，请查看当前安排");
        if(!choice.matches("pool|tomorrow|later|micro"))throw new IllegalArgumentException("请选择缓一缓的方式");
        if(QuotaGoals.isSession(task))throw new IllegalArgumentException("计次预约请从目标卡改期");
        JSONObject model=state.getJSONObject("ml_state");
        int[] votes=new int[4];votes[LocalMlEngine.manualPeriod(now,zone)]=-1;LocalMlEngine.learnManualSlots(model,votes);
        task.put("resistance_count",task.optInt("resistance_count")+1);
        if("micro".equals(choice)){task.put("starter_2min","先做两分钟，再决定是否继续");return;}
        task.remove("started_at");task.remove("departure_reminder_at");
        assign(task,0,0);
        if(!"pool".equals(choice))place(state,task,"tomorrow".equals(choice)?at(day(now,zone).plusDays(1),450,zone):now+60*MIN,zone,false,0);
    }
    public static void checkout(JSONObject state,JSONObject task,String choice,String detail,long now,ZoneId zone)throws Exception {
        checkout(state,task,choice,detail,now,zone,0);
    }
    static void checkout(JSONObject state,JSONObject task,String choice,String detail,long now,ZoneId zone,int minutes)throws Exception{
        if(minutes<0||minutes>10080)throw new IllegalArgumentException("本段实际用时应为 1–10080 分钟");
        if(finishFixed(task,now)||!open(task)) return;
        long plannedEnd=end(task), scheduled=task.optLong("start");
        if(QuotaGoals.isSession(task)&&scheduled>now)throw new IllegalArgumentException("到目标预约时间后再打卡");
        if(QuotaGoals.isSession(task)&&"extend".equals(choice))throw new IllegalArgumentException("计次目标需要遵守允许时段");
        if(due(task,now)&&"early".equals(choice)) throw new IllegalArgumentException("请在首页选择结账方式");
        if(!"early".equals(choice)&&!due(task,now)) throw new IllegalArgumentException("任务尚未到结账时间");
        boolean finalAssessment="just_right".equals(choice)||"too_long".equals(choice);
        long accumulated=task.optLong("accumulated_min"),segment=Math.max(1,(plannedEnd-scheduled)/MIN);
        long timedStart=task.optLong("started_at");
        long timedEnd=due(task,now)&&!"overtime".equals(choice)?plannedEnd:now;
        long measuredSegment=minutes>0?minutes:timedStart>0&&timedEnd>timedStart?Math.max(1,(timedEnd-timedStart)/MIN):0;
        long previousMeasured=task.optLong("accumulated_measured_min");
        boolean missingPrior=task.optBoolean("missing_segment",accumulated>0&&!task.has("accumulated_measured_min"));
        if("need_more".equals(choice)){
            if(QuotaGoals.isSession(task))throw new IllegalArgumentException("计次目标需要遵守允许时段");
            int duration=(int)Math.min(720,Math.max(10,5*Math.ceil(segment/10d)));
            JSONObject tail=child(task," · 续做",duration);
            String family=task.optString("family_title",task.getString("title"));
            tail.put("family_title",family).put("family_plan_min",task.optInt("family_plan_min",task.getInt("duration")))
                .put("title",family.substring(0,Math.min(94,family.length()))+" · 续做")
                .put("accumulated_measured_min",previousMeasured+measuredSegment).put("missing_segment",missingPrior||measuredSegment==0)
                .put("accumulated_min",accumulated+(measuredSegment>0?measuredSegment:segment)).put("first_segment_min",task.optLong("first_segment_min",segment))
                .put("duration_source","continuation");
            task.put("done",true).put("completedAt",plannedEnd).put("checkout_type","continued").put("sample_confidence",0)
                .put("continuation_task_id",tail.getString("id"));
            place(state,tail,now,zone,false,0);
            state.getJSONArray("tasks").put(tail);
            return;
        }
        boolean overBudget="too_long".equals(choice);
        if(finalAssessment)choice="on_time_forgot";
        if(!choice.matches("early|on_time_forgot|overtime|emergency_paused|split_tail|extend")) throw new IllegalArgumentException("请选择结账方式");
        if("extend".equals(choice)) {
            extend(state,task,plannedEnd,now,zone);
            return;
        }
        long started=task.optLong("started_at");
        long finished="on_time_forgot".equals(choice)?plannedEnd:now;
        Object actual=started>0&&finished>started?(Object)((finished-started)/(double)MIN):JSONObject.NULL;
        boolean estimated="early".equals(choice)&&"flex".equals(task.optString("kind"))&&started==0&&scheduled>0&&now>scheduled&&now<plannedEnd;
        if(estimated){
            actual=(now-scheduled)/(double)MIN;
            task.put("energy_at_start",state.getJSONObject("meta").getInt("energy"))
                .put("prev_course_focus",previousFocus(previousCourse(state,scheduled)));
        }
        if("on_time_forgot".equals(choice)) actual=(plannedEnd-scheduled)/(double)MIN;
        if("emergency_paused".equals(choice)) actual=JSONObject.NULL;
        task.put("done",true).put("completedAt",finished).put("checkout_type",choice)
            .put("actual_duration_min",actual).put("checkout_at",now).put("is_early_done","early".equals(choice)&&scheduled>0&&now<plannedEnd);
        double confidence="on_time_forgot".equals(choice)?.25:estimated?.6:"emergency_paused".equals(choice)?0:actual==JSONObject.NULL&&!"split_tail".equals(choice)?0:1;
        task.put("sample_confidence",task.optBoolean("external_blocked")?0:confidence);
        boolean timed=started>0&&("early".equals(choice)||"overtime".equals(choice));
        boolean observed=minutes>0||timed;
        task.put("budget_min",task.optInt("family_plan_min",task.optInt("budget_min",task.getInt("duration"))));
        if(finalAssessment)task.put("duration_feedback",overBudget?"long":"right");
        if(observed&&!missingPrior&&!"split_tail".equals(choice)&&!"emergency_paused".equals(choice)){
            task.put("actual_duration_min",previousMeasured+measuredSegment).put("duration_evidence","measured")
                .put("settled_total",true).put("sample_confidence",task.optBoolean("external_blocked")?0:1);
        }else{
            if(actual instanceof Number)task.put("estimated_duration_min",accumulated+((Number)actual).doubleValue());
            task.put("duration_evidence","estimated").put("actual_duration_min",JSONObject.NULL).put("sample_confidence",0);
            if("on_time_forgot".equals(choice)&&!finalAssessment)task.put("sample_confidence",.25);
        }
        JSONObject model=state.getJSONObject("ml_state");
        if("split_tail".equals(choice)) task.put("underestimated",true);
        LocalMlEngine.learn(model,task,zone);
        JSONObject meta=state.getJSONObject("meta");
        if("emergency_paused".equals(choice)) {
            meta.put("energy",Math.max(1,meta.getInt("energy")-1));
            emergency(state,detail.isEmpty()?task.getString("title"):detail,now);
            shiftFlexible(state,task,plannedEnd,now+10*MIN,now,zone);
            if(QuotaGoals.isSession(task))return; // The rolling scheduler books a replacement within the goal window.
            JSONObject resume=child(task," · 继续",task.getInt("duration"));
            task.put("continuation_task_id",resume.getString("id"));
            place(state,resume,now+10*MIN,zone,false,0);
            state.getJSONArray("tasks").put(resume);
        } else if("split_tail".equals(choice)) {
            if(QuotaGoals.isSession(task))return;
            JSONObject tail=child(task," · 尾巴",LocalMlEngine.tailMinutes(model,task.getInt("duration")));
            task.put("continuation_task_id",tail.getString("id"));
            place(state,tail,now,zone,false,0);
            state.getJSONArray("tasks").put(tail);
        } else {
            boolean early=task.optBoolean("is_early_done");
            if(early) task.put("protected_from",Math.max(now,scheduled)).put("protected_until",plannedEnd);
            boolean earlyReward=early&&"flex".equals(task.optString("kind"))&&plannedEnd-Math.max(now,scheduled)>=10*MIN;
            int tokens=(earlyReward||early&&"fixed".equals(task.optString("kind"))?25:10)*(task.optBoolean("double_reward")?2:1);
            task.put("early_reward",earlyReward).put("reward_granted",tokens);
            meta.put("tokens",Math.min(Integer.MAX_VALUE,(long)meta.getInt("tokens")+tokens));
            LocalDate today=day(finished,zone);
            String last=meta.optString("last_completion_day");
            if(last.compareTo(today.toString())<0) {
                long streak=today.minusDays(1).toString().equals(last)?meta.getInt("streak_days"):0;
                meta.put("streak_days",Math.min(Integer.MAX_VALUE,streak+1)).put("last_completion_day",today.toString());
            }
            if("overtime".equals(choice)) shiftFlexible(state,task,plannedEnd,now,now,zone);
        }
        state.getJSONArray("event_log").put(new JSONObject().put("type","checkout").put("choice",choice).put("id",task.getString("id")).put("ts",now));
    }
    static void reportEarly(JSONObject state,JSONObject task,long now,ZoneId zone)throws Exception {
        long completed=task.optLong("completedAt");
        if(!task.optBoolean("done")||!"on_time_forgot".equals(task.optString("checkout_type"))
            ||task.optDouble("sample_confidence",0)!=.25||task.optBoolean("sample_corrected")
            ||now-task.optLong("checkout_at",completed)>5_500)
            throw new IllegalArgumentException("这笔反馈已结束");
        task.put("sample_corrected",true).put("sample_earlier",true);
        LocalMlEngine.refit(state,zone);
    }
    static void correctDuration(JSONObject state,JSONObject task,int minutes,ZoneId zone)throws Exception {
        if(!task.optBoolean("done")||!"on_time_forgot".equals(task.optString("checkout_type"))||task.optBoolean("sample_corrected")
            ||task.optDouble("sample_confidence",0)!=.25)throw new IllegalArgumentException("这笔用时已经确认");
        long started=Math.max(task.optLong("start"),task.optLong("started_at"));
        if(minutes<1||started<=0||minutes*MIN>task.optLong("completedAt")-started)
            throw new IllegalArgumentException("请填写从开始到原定结束之间的分钟数");
        if(task.optLong("accumulated_min")>0&&task.optBoolean("missing_segment",!task.has("accumulated_measured_min")))throw new IllegalArgumentException("前段未实测，无法确认整个任务的实际用时");
        task.put("duration_evidence","measured").put("actual_duration_min",task.optLong("accumulated_measured_min")+minutes).put("sample_confidence",1).put("sample_corrected",true);
        LocalMlEngine.refit(state,zone);
    }
    private static JSONObject child(JSONObject task,String suffix,int duration)throws Exception {
        String name=task.getString("title");
        return new JSONObject().put("id",UUID.randomUUID().toString()).put("parent_task_id",task.getString("id"))
            .put("kind","flex").put("title",name.substring(0,Math.min(name.length(),100-suffix.length()))+suffix)
            .put("done",false).put("duration",duration).put("priority",task.getInt("priority")).put("chain_state","ready")
            .put("location",task.isNull("location")?"":task.optString("location")).put("note",task.optString("note",""))
            .put("starter_2min",task.optString("starter_2min","")).put("water_friendly",task.optBoolean("water_friendly"))
            .put("focus_level",task.optBoolean("water_friendly")?"water":JSONObject.NULL)
            .put("deadline",task.opt("deadline")).put("outdoor",task.opt("outdoor"))
            .put("needs_travel",task.opt("needs_travel")).put("commute_min",task.opt("commute_min"))
            .put("indoor_alt",task.opt("indoor_alt")).put("place_type",task.opt("place_type"))
            .put("chain_id",task.opt("chain_id")).put("chain_step",task.optInt("chain_step"));
    }
    private static boolean overlaps(long from,long until,long start,long end){
        return start>0&&end>start&&from<end&&start<until;
    }
    private static void extend(JSONObject state,JSONObject task,long from,long now,ZoneId zone)throws Exception{
        long until=now+30*MIN, deadline=task.optLong("deadline");
        if(!"flex".equals(task.optString("kind"))||deadline>0&&until>deadline)
            throw new IllegalArgumentException("延长会超过任务截止，请选择切尾巴");
        if(firstBoundary(from,until,zone)<until||errand(task)&&until>at(day(from,zone),1260,zone))
            throw new IllegalArgumentException("延长会碰到休息或外出红线，请选择切尾巴");
        for(JSONObject other:tasks(state)){
            if(overlaps(from,until,other.optLong("protected_from",other.optLong("completedAt")),other.optLong("protected_until")))
                throw new IllegalArgumentException("延长会碰到受保护的休息时间，请选择切尾巴");
            if(other==task||!open(other)||other.optBoolean("cancelled"))continue;
            long start=other.optLong("start"), started=other.optLong("started_at");
            boolean fixed="fixed".equals(other.optString("kind"));
            if((fixed||started>0||start>0&&start<=now)&&
                (overlaps(from,until,start,end(other))||
                    started>0&&overlaps(from,until,started,start>0?Math.max(end(other),now+MIN):Long.MAX_VALUE)))
                throw new IllegalArgumentException("延长会与「"+other.optString("title")+"」冲突，请选择切尾巴");
        }
        JSONObject trial=new JSONObject(state.toString());
        JSONObject extended=find(trial.getJSONArray("tasks"),"id",task.getString("id"));
        extended.put("end",until);
        if(!shiftFlexible(trial,extended,from,until,now,zone))
            throw new IllegalArgumentException("延长后有任务无法在截止前改期，请选择切尾巴");
        for(JSONObject original:tasks(state)){
            JSONObject changed=find(trial.getJSONArray("tasks"),"id",original.getString("id"));
            for(String key:new String[]{"start","end","chain_state","planned_core_min","planning_buffer_min"}){
                if(!java.util.Objects.equals(original.opt(key),changed.opt(key)))original.put(key,changed.opt(key));
            }
        }
    }
    private static boolean shiftFlexible(JSONObject state,JSONObject original,long from,long until,long now,ZoneId zone)throws Exception {
        if(until<=from) return true;
        List<JSONObject> tasks=tasks(state);
        tasks.sort(Comparator.comparingLong(t->t.optLong("start")));
        long cursor=until+state.getJSONObject("prefs").getInt("breakMinutes")*MIN;
        boolean allPlaced=true;
        for(JSONObject t:tasks) {
            long start=t.optLong("start");
            if(t==original||QuotaGoals.isSession(t)||!open(t)||!"flex".equals(t.optString("kind"))||t.optLong("started_at")>0||start<from||start>=cursor||end(t)<=now)continue;
            allPlaced &= place(state,t,cursor,zone,!t.isNull("review_kind"),start);
            if(t.optLong("start")>0) cursor=end(t)+state.getJSONObject("prefs").getInt("breakMinutes")*MIN;
        }
        return allPlaced;
    }
    private static int hhmm(String time) {return Integer.parseInt(time.substring(0,2))*60+Integer.parseInt(time.substring(3,5));}
    static boolean place(JSONObject state,JSONObject task,long earliest,ZoneId zone,boolean review,long avoid)throws Exception {
        return place(state,task,earliest,zone,review,avoid,new JSONArray());
    }
    static boolean place(JSONObject state,JSONObject task,long earliest,ZoneId zone,boolean review,long avoid,JSONArray rejected)throws Exception {
        long chosen=0,chosenLength=0;
        double score=-Double.MAX_VALUE;
        JSONObject prefs=state.getJSONObject("prefs"),model=state.getJSONObject("ml_state");
        JSONObject meta=state.getJSONObject("meta");
        int energy=meta.getInt("energy");
        JSONObject estimate=LocalMlEngine.predict(model,task,energy,earliest,zone);
        int core=estimate.getInt("mu"),sigma=estimate.getInt("sigma");
        long coreLength=core*MIN;
        boolean exam="exam".equals(meta.optString("mode"));
        JSONArray heat=ResourceContention.heat(state,task,zone);
        boolean outdoors=errand(task);
        int currentMinute=LocalMlEngine.minute(earliest,zone);
        boolean daytimeRoute=outdoors&&(currentMinute>=1260||currentMinute<450);
        int dayStart=Math.max(450,hhmm(prefs.getString("start"))), dayEnd=Math.min(outdoors?1260:1380,hhmm(prefs.getString("end")));
        long gap=prefs.getInt("breakMinutes")*MIN;
        List<long[]> occupied=new ArrayList<>();
        List<JSONObject> courses=new ArrayList<>();
        for(JSONObject t:tasks(state)) {
            if(t==task||t.optString("id").equals(task.optString("id")))continue;
            if((review||daytimeRoute)&&"fixed".equals(t.optString("kind"))&&!t.optBoolean("cancelled")&&t.optLong("start")>0)courses.add(t);
            long from=t.optLong("start"),until=end(t);
            boolean fixed="fixed".equals(t.optString("kind"));
            if(!t.optBoolean("cancelled")&&from>0&&(open(t)||fixed&&until<=earliest&&until>earliest-180*MIN)){
                long before=CampusRules.bookingTravel(state,task,t,from,earliest,zone)*MIN;
                long after=CampusRules.bookingTravel(state,t,task,until,earliest,zone)*MIN;
                occupied.add(new long[]{from-Math.max(gap,before),until+Math.max(gap,after),fixed?1:0});
            }
            if(t.optLong("protected_until")>earliest) occupied.add(new long[]{t.optLong("protected_from",t.optLong("completedAt")),t.optLong("protected_until"),0});
        }
        if(rejected.length()>300)throw new IllegalArgumentException("这次已试过很多时段，请调整截止时间或可用时段");
        for(int i=0;i<rejected.length();i++){
            JSONArray span=rejected.getJSONArray(i);
            long from=span.getLong(0),until=span.getLong(1);
            if(from>0&&until>from)occupied.add(new long[]{from,until,0});
        }
        occupied.sort(Comparator.comparingLong(a->a[0]));
        courses.sort(Comparator.comparingLong(TaskIntelligence::end));
        JSONObject previous=null;
        int course=0;
        LocalDate first=day(earliest,zone);
        JSONArray manualPrefs=LocalMlEngine.manualSlotPrefs(model);
        boolean manualBias=manualPrefs.optInt(0)!=0||manualPrefs.optInt(1)!=0||manualPrefs.optInt(2)!=0;
        boolean clearFound=false;
        for(int d=0;d<7;d++){
            LocalDate date=first.plusDays(d);
            long cursor=Math.max(earliest,at(date,dayStart,zone));
            long limit=Math.min(at(date,dayEnd,zone),task.optLong("deadline",Long.MAX_VALUE));
            int block=0;
            for(long start=((cursor+5*MIN-1)/(5*MIN))*5*MIN;start+coreLength<=limit;start+=5*MIN){
                while(block<occupied.size()&&occupied.get(block)[1]<=start) block++;
                long[] next=block<occupied.size()?occupied.get(block):null;
                boolean conservative=exam||next!=null&&next[2]==1&&next[0]<at(date,dayEnd,zone)&&firstBoundary(start,next[0],zone)==next[0];
                long length=coreLength+(conservative?sigma*MIN:0);
                if(start+length>limit)continue;
                boolean conflict=false;
                for(int i=block;i<occupied.size()&&occupied.get(i)[0]<start+length;i++) if(occupied.get(i)[1]>start){conflict=true;break;}
                if(conflict||start==avoid||firstBoundary(start,start+length,zone)<start+length) continue;
                while(course<courses.size()&&end(courses.get(course))<=start)previous=courses.get(course++);
                boolean congested=ResourceContention.hits(heat,start,start+length,zone);
                clearFound|=!congested;
                double penalty=congested?100:0;
                if(!review){
                    if(!manualBias&&!daytimeRoute&&!congested){assignEstimated(task,start,length,core,sigma);return true;}
                    JSONObject graph=state.getJSONObject("campus_graph");
                    String destination=CampusRules.building(task,graph,state);
                    boolean nearby=previous!=null&&start-end(previous)<=60*MIN&&!destination.isEmpty()
                        &&destination.equals(CampusRules.building(previous,graph,state));
                    int minute=LocalMlEngine.minute(start,zone);
                    boolean afterMeal=minute>=780&&minute<=810||minute>=1140&&minute<=1170;
                    double routeBonus=daytimeRoute?(nearby?2:0)+(afterMeal?1:0):0;
                    double rank=routeBonus-(start-earliest)/(24d*60*MIN)-penalty+LocalMlEngine.manualSlotScore(model,start,zone);
                    if(rank>score){score=rank;chosen=start;chosenLength=length;}
                    continue;
                }
                JSONObject nearby=previous!=null&&start-end(previous)<=6*60*MIN?previous:null;
                int route=CampusRules.commuteFrom(state,task,start,zone,CampusRules.badWeather(state,earliest),nearby);
                double[] values=reviewFeatures(model,task,start,earliest,cursor,avoid,route,energy,zone);
                double rank=LocalMlEngine.reviewScore(model,values)-penalty+LocalMlEngine.manualSlotScore(model,start,zone);
                if(rank>score){score=rank;chosen=start;chosenLength=length;}
            }
            if(daytimeRoute&&!review&&clearFound)break;
        }
        assignEstimated(task,chosen,chosenLength,core,sigma);
        return chosen>0;
    }
    private static void assignEstimated(JSONObject task,long start,long length,int core,int sigma)throws Exception{
        assign(task,start,length);
        task.put("planned_core_min",start>0?(Object)core:JSONObject.NULL)
            .put("planning_buffer_min",start>0&&length==core*MIN?sigma*.5:0);
    }
    private static void assign(JSONObject task,long start,long length)throws Exception {
        task.put("start",start>0?(Object)start:JSONObject.NULL).put("end",start>0?(Object)(start+length):JSONObject.NULL)
            .put("chain_state",start>0?"scheduled":"ready");
    }
    static void recordEmergency(JSONObject state,String id,String reason,long now,ZoneId zone)throws Exception{
        JSONObject task=id.isEmpty()?null:find(state.getJSONArray("tasks"),"id",id);
        if(!id.isEmpty()&&(task==null||!open(task)||!"flex".equals(task.optString("kind"))||
            task.optLong("start")>now||task.optLong("start")<=0&&task.optLong("started_at")<=0))
            throw new IllegalArgumentException("只能为已经开始的可调任务登记免责");
        if(task==null&&id.isEmpty()){
            for(JSONObject candidate:tasks(state))if(open(candidate)&&"flex".equals(candidate.optString("kind"))&&
                (candidate.optLong("started_at")>0||candidate.optLong("start")>0&&candidate.optLong("start")<=now&&end(candidate)>now)){
                task=candidate;break;
            }
        }
        if(task!=null&&due(task,now)){checkout(state,task,"emergency_paused",reason,now,zone);return;}
        emergency(state,reason,now);
        long until=now+10*MIN;
        if(task!=null){
            task.put("started_at",JSONObject.NULL).put("actual_duration_min",JSONObject.NULL).put("sample_confidence",0)
                .put("external_blocked",true).remove("start_delay_min");
            if(QuotaGoals.isSession(task)){
                task.put("done",true).put("completedAt",now).put("checkout_type","emergency_paused").put("chain_state","done");
            }else place(state,task,until,zone,!task.isNull("review_kind"),task.optLong("start"));
        }
        shiftFlexible(state,task,now,until,now,zone);
    }
    public static void emergency(JSONObject state,String label,long now)throws Exception {
        JSONArray rows=state.getJSONArray("emergency_logs");
        JSONObject row=find(rows,"label",label);
        if(row==null){row=new JSONObject().put("id",UUID.randomUUID().toString()).put("label",label).put("count",0).put("target",3).put("period","最近 45 天");rows.put(row);}
        JSONArray old=row.optJSONArray("occurrences"),times=new JSONArray();
        if(old!=null)for(int i=0;i<old.length();i++)if(old.getLong(i)>=now-45*1440*MIN)times.put(old.getLong(i));
        if(times.length()==0||now-times.getLong(times.length()-1)>=6*60*MIN)times.put(now);
        row.put("occurrences",times).put("count",times.length());
        if(times.length()>=3){
            long last=times.getLong(times.length()-1), first=times.getLong(0);
            double interval=(last-first)/(double)(times.length()-1);
            row.put("cycle_days",Math.round(interval/(1440*MIN)*10)/10d)
                .put("ask_at",last+Math.round(.8*interval)).put("next_expected_at",last+Math.round(interval));
        } else {row.remove("ask_at");row.remove("next_expected_at");row.remove("cycle_days");}
    }
    static void createReview(JSONObject state,JSONObject response,long now,ZoneId zone)throws Exception {
        JSONArray pieces=response.getJSONArray("pieces");
        String parent=UUID.randomUUID().toString();
        java.util.Set<String> kinds=new java.util.HashSet<>();
        for(int i=0;i<pieces.length();i++){
            JSONObject piece=pieces.getJSONObject(i);
            String kind=piece.getString("kind");
            if(!kind.matches("concept|quiz|mistakes")||!kinds.add(kind)||piece.getInt("duration")<5||piece.getInt("duration")>60)
                throw new IllegalArgumentException("复习步骤格式无效");
        }
        if(kinds.size()!=3)throw new IllegalArgumentException("需要三个复习步骤");
        LocalDate today=day(now,zone);
        for(int stage=0;stage<REVIEW_DAYS.length;stage++)for(int i=0;i<pieces.length();i++){
            JSONObject piece=pieces.getJSONObject(i);String kind=piece.getString("kind"), title=piece.getString("title");
            JSONObject task=new JSONObject().put("id",UUID.randomUUID().toString()).put("parent_task_id",parent).put("kind","flex")
                .put("title",title).put("duration",piece.getInt("duration")).put("priority",2).put("done",false)
                .put("review_kind",kind).put("ebbinghaus_stage",stage+1).put("water_friendly","mistakes".equals(kind))
                .put("focus_level","mistakes".equals(kind)?"water":"quiz".equals(kind)?"hard":JSONObject.NULL)
                .put("starter_2min",piece.optString("starter_2min",""));
            CampusRules.chooseReviewLocation(state,task,now);
            LocalDate target=today.plusDays(REVIEW_DAYS[stage]);
            task.put("review_earliest",at(target,0,zone)).put("deadline",at(target.plusDays(1),1380,zone));
            place(state,task,at(target,0,zone),zone,true,0);
            state.getJSONArray("tasks").put(task);
        }
    }
    static void reviewFeedback(JSONObject state,JSONObject task,String reason,boolean good,long now,ZoneId zone)throws Exception {
        reviewFeedback(state,task,reason,good,now,zone,new JSONArray());
    }
    private static double[] reviewFeatures(JSONObject model,JSONObject task,long start,long earliest,long cursor,long avoid,int route,int energy,ZoneId zone)throws Exception{
        int slot=LocalMlEngine.minute(start,zone)/120;
        double predicted=model.getJSONObject("energy_curve").optDouble(Integer.toString(slot),energy);
        int target="quiz".equals(task.optString("review_kind"))?8:"concept".equals(task.optString("review_kind"))?6:3;
        return new double[]{1-(start-earliest)/(7d*1440*MIN),1-Math.abs(predicted-target)/10,
            1-Math.min(route,30)/30d,avoid>0?Math.min(1,Math.abs(start-avoid)/(90d*MIN)):1-(start-cursor)/(24d*60*MIN)};
    }
    static void recordReviewDecline(JSONObject state,String id,long now)throws Exception{
        JSONArray feedback=state.getJSONArray("review_feedback_logs");
        if(find(feedback,"batch_id",id)==null)
            feedback.put(new JSONObject().put("batch_id",id).put("reason","batch_declined").put("accepted",false).put("at",now));
    }
    static JSONObject reviewFeedbackCounts(JSONObject state)throws Exception{
        JSONArray feedback=state.getJSONArray("review_feedback_logs");
        JSONObject counts=new JSONObject();
        for(int i=Math.max(0,feedback.length()-100);i<feedback.length();i++){
            JSONObject row=feedback.getJSONObject(i);
            String reason=row.optBoolean("accepted")?"accepted":row.optString("reason");
            if(reason.matches("accepted|tired|far|time|batch_declined"))counts.put(reason,counts.optInt(reason)+1);
        }
        return counts;
    }
    static void reviewFeedback(JSONObject state,JSONObject task,String reason,boolean good,long now,ZoneId zone,JSONArray rejected)throws Exception {
        if(!open(task)||task.optLong("started_at")>0||!task.optString("review_kind").matches("concept|quiz|mistakes")||!good&&!reason.matches("tired|far|time"))
            throw new IllegalArgumentException("复习卡不可调整");
        long original=task.optLong("start");
        long originalLength=original>0?end(task)-original:0;
        Object originalCore=task.opt("planned_core_min"), originalBuffer=task.opt("planning_buffer_min");
        JSONObject model=state.getJSONObject("ml_state");
        double[] features=null;
        if(good&&original>0){
            long earliest=Math.min(original,Math.max(now,task.optLong("review_earliest")));
            long window=at(day(original,zone),Math.max(450,hhmm(state.getJSONObject("prefs").getString("start"))),zone);
            JSONObject previous=previousCourse(state,original);
            if(previous!=null&&original-end(previous)>360*MIN)previous=null;
            int route=CampusRules.commuteFrom(state,task,original,zone,CampusRules.badWeather(state,earliest),previous);
            features=reviewFeatures(model,task,original,earliest,Math.max(earliest,window),0,route,
                state.getJSONObject("meta").getInt("energy"),zone);
        }
        LocalMlEngine.reviewFeedback(model,reason,good,features);
        if(!good&&"tired".equals(reason)) {
            JSONObject meta=state.getJSONObject("meta");
            int energy=Math.max(1,meta.getInt("energy")-1);
            meta.put("energy",energy);
            LocalMlEngine.energy(model,energy,now,zone);
        }
        if(!good&&!place(state,task,Math.max(now,task.optLong("review_earliest")),zone,true,original,rejected)){
            assign(task,original,originalLength);
            task.put("planned_core_min",originalCore).put("planning_buffer_min",originalBuffer);
            throw new IllegalArgumentException("截止前没有其它能容纳这项复习的空档");
        }
        state.getJSONArray("review_feedback_logs").put(new JSONObject().put("task_id",task.getString("id"))
            .put("accepted",good).put("reason",reason).put("at",now).put("old_start",original).put("new_start",task.optLong("start")));
    }
    private TaskIntelligence() {}
}
