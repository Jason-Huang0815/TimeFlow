package cn.shunshi.personal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class LocalMlEngine {
    static final long MIN = 60000L;
    static final String[] ARMS = {"capsule", "micro_todo", "pure_rest"};
    static final double[] REVIEW_DEFAULT = {3, 2, 1.5, 1};
    static JSONObject defaults() throws Exception {
        return new JSONObject().put("sample_count", 0).put("duration_weights", new JSONArray())
            .put("risk_effective_samples",0d).put("risk_weights", new JSONArray()).put("mean_error", 0).put("linucb", new JSONObject())
            .put("underestimate_count",0).put("split_bias",0)
            .put("effective_samples",JSONObject.NULL).put("residual_variance",.04)
            .put("energy_curve", new JSONObject()).put("peak_factor", 1.15)
            .put("review_weights", new JSONArray(REVIEW_DEFAULT)).put("manual_slot_prefs",new JSONArray());
    }
    static JSONArray manualSlotPrefs(JSONObject model){
        JSONArray raw=model.optJSONArray("manual_slot_prefs"),result=new JSONArray();
        for(int i=0;i<4;i++)result.put(raw==null?0:Math.max(-12,Math.min(12,raw.optInt(i))));
        return result;
    }
    static int manualPeriod(long time,ZoneId zone){
        int minute=minute(time,zone);
        return minute<720?0:minute<1080?1:2;
    }
    static void learnManualSlots(JSONObject model,int[] votes)throws Exception{
        JSONArray scores=manualSlotPrefs(model);
        for(int i=0;i<4;i++)if(votes[i]!=0){
            int observation=votes[i]>0?12:-12;
            scores.put(i,(int)Math.round(ewma(scores.optInt(i),observation)));
        }
        model.put("manual_slot_prefs",scores);
    }
    static double manualSlotScore(JSONObject model,long time,ZoneId zone){
        JSONArray prefs=model.optJSONArray("manual_slot_prefs");
        return prefs==null?0:clip(prefs.optInt(manualPeriod(time,zone)),-12,12)/48d;
    }
    static double clip(double value, double low, double high) { return Math.max(low, Math.min(high, value)); }
    static int minute(long time, ZoneId zone) {
        java.time.LocalTime local = Instant.ofEpochMilli(time).atZone(zone).toLocalTime();
        return local.getHour() * 60 + local.getMinute();
    }
    static boolean peak(long time, ZoneId zone) {
        int m = minute(time, zone);
        return m >= 450 && m < 500 || m >= 690 && m < 780 || m >= 1050 && m < 1140;
    }
    static double ewma(double old, double observation) { return old * .8 + observation * .2; }
    private static double[] features(JSONObject model, JSONObject task, int energy, long when, ZoneId zone) {
        double angle = 2 * Math.PI * minute(when, zone) / 1440;
        String focus = task.optString("prev_course_focus");
        return new double[]{1, Math.sin(angle), Math.cos(angle), "hard".equals(focus) ? 1 : 0,
            "water".equals(focus) ? 1 : 0, (energy - 5.5) / 4.5, model.optDouble("mean_error", 0)};
    }
    private static double dot(JSONArray weights, double[] x) {
        if (weights == null) return 0;
        double result = 0;
        for (int i = 0; i < x.length; i++) result += weights.optDouble(i, 0) * x[i];
        return result;
    }
    public static JSONObject predict(JSONObject model, JSONObject task, int energy, long when, ZoneId zone) throws Exception {
        int planned = task.optInt("duration", 30);
        double[] x = features(model, task, energy, when, zone);
        double trained = durationWeight(model);
        double rule = .16 + (10-energy)*.045 + ("hard".equals(task.optString("prev_course_focus"))?.1:0);
        double riskTrained=clip((model.optDouble("risk_effective_samples",0)-19)/20d,0,1);
        double risk = rule * (1-riskTrained) + riskTrained / (1 + Math.exp(-dot(model.optJSONArray("risk_weights"), x)));
        double bias=.2*model.optDouble("split_bias",0);
        long mu=Math.round(clip(planned*(1+trained*(dot(model.optJSONArray("duration_weights"),x)+bias)),Math.max(5,Math.ceil(planned*.65)),720));
        double variance=(1-trained)*.04+trained*model.optDouble("residual_variance",.04);
        long sigma=Math.round(planned*Math.sqrt(clip(variance,0,2.25)));
        return new JSONObject().put("pred_duration_min",mu).put("mu",mu).put("sigma",sigma)
            .put("min_duration",Math.max(5,mu-sigma)).put("max_duration",mu+sigma)
            .put("procrastination_risk", Math.round(clip(risk,0,1)*1000)/1000d);
    }
    static String canonicalTitle(JSONObject state,String title){
        String key=java.text.Normalizer.normalize(title,java.text.Normalizer.Form.NFKC).toLowerCase(java.util.Locale.ROOT);
        key=key.replaceAll("(?<![a-z0-9])os(?![a-z0-9])","操作系统").replaceAll("(?<![a-z0-9])ai(?![a-z0-9])","人工智能");
        JSONArray slang=state.optJSONArray("slang_dict");
        java.util.TreeMap<String,String> terms=new java.util.TreeMap<>((a,b)->a.length()==b.length()?a.compareTo(b):Integer.compare(b.length(),a.length()));
        terms.put("计组","计算机组成原理");terms.put("大物","大学物理");
        if(slang!=null)for(int i=0;i<slang.length();i++){
            JSONObject row=slang.optJSONObject(i);
            if(row!=null&&row.optString("term").length()>=2&&!row.isNull("meaning"))terms.put(row.optString("term").toLowerCase(java.util.Locale.ROOT),row.optString("meaning"));
        }
        for(java.util.Map.Entry<String,String> term:terms.entrySet())key=key.replace(term.getKey(),term.getValue());
        return key.replaceAll("[\\s·，。]+","").replaceFirst("^(完成|提交|做完)","").replaceAll("(继续|续做|尾巴)$","");
    }
    // Keep instance markers until duplicate matching has compared them. Family estimates ignore them.
    private static final java.util.regex.Pattern INSTANCE=java.util.regex.Pattern.compile(
        "(?:第[零〇一二两三四五六七八九十百千万0-9]+(?:单元|部分|[章节次讲周题回篇册组期])|(?:chapter|part|section|ch)[.]?[0-9]+|(?<=作业|报告|练习)[一二三四五六七八九十]+$)|[（(][上中下][）)]|(?:[上中下](?:篇|册|部|半))$|[0-9]+");
    static String taskFamily(JSONObject state,String title){
        return INSTANCE.matcher(canonicalTitle(state,title)).replaceAll("");
    }
    static String markers(String title){
        java.util.regex.Matcher matcher=INSTANCE.matcher(title);
        StringBuilder result=new StringBuilder();
        while(matcher.find())result.append('/').append(matcher.group());
        return result.toString();
    }
    private static final java.util.regex.Pattern TASK_TYPE=java.util.regex.Pattern.compile(
        "(实验报告|作业|报告|复习|预习|测验|考试|论文|练习|打卡|项目|实验|任务)$");

    private static String normalizeTitle(String title){
        return java.text.Normalizer.normalize(title,java.text.Normalizer.Form.NFKC)
            .toLowerCase(java.util.Locale.ROOT).replaceAll("[\\p{Z}\\s\\p{P}\\p{S}]+","")
            .replaceFirst("^(完成|提交|做完)","").replaceFirst("(继续|续做|尾巴)$","");
    }
    private static String taskType(String title){
        java.util.regex.Matcher suffix=TASK_TYPE.matcher(title);
        return suffix.find()?suffix.group():"";
    }
    private static java.util.Set<String> titlePairs(String value){
        java.util.Set<String> result=new java.util.HashSet<>();
        for(int i=1;i<value.length();i++)result.add(value.substring(i-1,i+1));
        return result;
    }
    static double titleSimilarity(String a,String b){
        String left=normalizeTitle(a),right=normalizeTitle(b);
        if(left.isEmpty()||right.isEmpty())return 0;
        if(left.equals(right))return 1;
        String leftType=taskType(left),rightType=taskType(right);
        if(!leftType.equals(rightType)&&!leftType.isEmpty()&&!rightType.isEmpty()
            &&!"任务".equals(leftType)&&!"任务".equals(rightType))return 0;
        String leftCore=left.substring(0,left.length()-leftType.length()),rightCore=right.substring(0,right.length()-rightType.length());
        String shorter=leftCore.length()<=rightCore.length()?leftCore:rightCore;
        String longer=leftCore.length()<=rightCore.length()?rightCore:leftCore;
        if(!shorter.isEmpty()&&shorter.equals(longer))return .99;
        if(shorter.matches("\\p{IsHan}{2,}")){
            int offset=0;
            for(int i=0;i<longer.length()&&offset<shorter.length();){
                int cp=longer.codePointAt(i);
                if(cp==shorter.codePointAt(offset))offset+=Character.charCount(cp);
                i+=Character.charCount(cp);
            }
            if(offset==shorter.length())return .98;
        }
        if(Math.min(left.length(),right.length())<3)return 0;
        if(left.contains(right)||right.contains(left))return .97;
        java.util.Set<String> first=titlePairs(left),second=titlePairs(right);
        int total=first.size()+second.size();
        first.retainAll(second);
        return 2d*first.size()/total;
    }
    static boolean measured(JSONObject task){
        if(!task.optBoolean("done")||task.optBoolean("cancelled")||task.optBoolean("external_blocked")||
            !"flex".equals(task.optString("kind"))||task.optDouble("actual_duration_min",0)<=0)return false;
        if(task.has("duration_evidence"))return "measured".equals(task.optString("duration_evidence"));
        String type=task.optString("checkout_type");
        return task.optBoolean("sample_corrected")&&!task.optBoolean("sample_earlier")||
            type.isEmpty()||task.optLong("started_at")>0&&!task.optBoolean("settled_total")&&type.matches("early|overtime");
    }
    static JSONObject familyEstimate(JSONObject state,String title)throws Exception{
        String family=taskFamily(state,title);
        double sum=0;int count=0;
        JSONObject archived=state.getJSONObject("ml_state").optJSONObject("archived_families");
        if(archived!=null)for(java.util.Iterator<String> it=archived.keys();it.hasNext();){
            String key=it.next();
            if(titleSimilarity(family,key)>.69){
                JSONObject a=archived.getJSONObject(key);sum+=a.getDouble("sum");count+=a.getInt("n");
            }
        }
        for(JSONObject t:TaskIntelligence.tasks(state)){
            if(measured(t)&&titleSimilarity(family,taskFamily(state,t.optString("family_title",t.optString("title"))))>.69){
                sum+=t.getDouble("actual_duration_min");count++;
            }
        }
        return new JSONObject().put("minutes",count==0?90:(int)Math.round(clip(sum/count,5,720))).put("count",count)
            .put("source",count==0?"默认 90 分钟":"参考 "+count+" 次同类实测");
    }
    static int familyDuration(JSONObject state,String title)throws Exception{
        JSONObject e=familyEstimate(state,title);return e.getInt("count")==0?0:e.getInt("minutes");
    }
    static void archiveMeasurement(JSONObject state,JSONObject task)throws Exception{
        if(!measured(task))return;
        JSONObject model=state.getJSONObject("ml_state"),families=model.optJSONObject("archived_families");
        if(families==null){families=new JSONObject();model.put("archived_families",families);}
        String key=taskFamily(state,task.optString("family_title",task.optString("title")));
        JSONObject row=families.optJSONObject(key);
        if(row==null){
            if(families.length()>=160)families.remove(families.keys().next());
            row=new JSONObject();families.put(key,row);
        }
        row.put("sum",row.optDouble("sum",0)+task.getDouble("actual_duration_min")).put("n",row.optInt("n")+1);
    }
    private static double durationWeight(JSONObject model){return clip((effectiveSamples(model)-19)/20d,0,1);}
    private static double effectiveSamples(JSONObject model){return model.optDouble("effective_samples",model.optInt("sample_count"));}
    static JSONObject predictTask(JSONObject state,JSONObject task,long when,ZoneId zone)throws Exception{
        String previous=TaskIntelligence.previousFocus(TaskIntelligence.previousCourse(state,when));
        return predictWithCourse(state.getJSONObject("ml_state"),task,state.getJSONObject("meta").optInt("energy",7),when,zone,previous);
    }
    private static JSONObject predictWithCourse(JSONObject model,JSONObject task,int energy,long when,ZoneId zone,String previous)throws Exception{
        JSONObject features=new JSONObject().put("duration",task.optInt("duration",30)).put("prev_course_focus",previous);
        return predict(model,features,energy,when,zone);
    }
    static JSONObject taskEstimates(JSONObject state,long now,ZoneId zone)throws Exception{
        return taskEstimates(state,now,zone,null);
    }
    static JSONObject taskEstimates(JSONObject state,long now,ZoneId zone,java.util.Set<String> candidates)throws Exception{
        JSONObject estimates=new JSONObject(), model=state.getJSONObject("ml_state");
        int energy=state.getJSONObject("meta").optInt("energy",7);
        String previous=TaskIntelligence.previousFocus(TaskIntelligence.previousCourse(state,now));
        for(JSONObject task:TaskIntelligence.tasks(state)) {
            String id=task.getString("id");
            if(task.optBoolean("cancelled")||task.optBoolean("done")||!"flex".equals(task.optString("kind"))||candidates!=null&&!candidates.contains(id))continue;
            estimates.put(id,predictWithCourse(model,task,energy,now,zone,previous)
                .put("learned_percent",Math.round(100*durationWeight(model)))
                .put("avoid_contention",ResourceContention.heat(state,task,zone)));
        }
        return estimates;
    }
    private static final long HOUR=60*MIN;
    private static final int[][] AVAILABLE={{450,690},{780,1050},{1140,1380}};

    public static JSONObject deadlineUrgencies(JSONObject state,long now,ZoneId zone)throws Exception {
        List<JSONObject> tasks=TaskIntelligence.tasks(state);
        List<JSONObject> candidates=new ArrayList<>();
        List<long[]> classes=new ArrayList<>(), hardClasses=new ArrayList<>();
        for(JSONObject t:tasks) {
            if(t.optBoolean("cancelled"))continue;
            if("flex".equals(t.optString("kind"))&&!t.optBoolean("done")&&t.optLong("deadline")>0)candidates.add(t);
            if(!"fixed".equals(t.optString("kind"))||t.optBoolean("done"))continue;
            long start=t.optLong("start"), end=TaskIntelligence.end(t);
            if(start<=0||end<=now||end<=start)continue;
            long[] span={Math.max(now,start),end};
            classes.add(span);
            if(!"water".equals(t.optString("focus_level")))hardClasses.add(span);
        }
        JSONObject result=new JSONObject();
        if(candidates.isEmpty())return result;
        Availability regular=new Availability(classes,now,zone), water=new Availability(hardClasses,now,zone);
        JSONObject model=state.getJSONObject("ml_state");
        int energy=state.getJSONObject("meta").getInt("energy");
        String previous=TaskIntelligence.previousFocus(TaskIntelligence.previousCourse(state,now));
        for(JSONObject t:candidates) {
            long deadline=t.optLong("deadline");
            JSONObject features=new JSONObject().put("duration",t.getInt("duration")).put("prev_course_focus",previous);
            JSONObject prediction=predict(model,features,energy,now,zone);
            int predicted=prediction.getInt("pred_duration_min");
            double risk=prediction.getDouble("procrastination_risk");
            double free=(t.optBoolean("water_friendly")?water:regular).freeUntil(deadline)/(double)MIN;
            double ratio=free/Math.max(15,predicted*(1+risk*.35));
            long remaining=deadline-now;
            String level, reason;
            String multiple=String.format(Locale.ROOT,"%.1f",ratio);
            if(remaining<=0){level="critical";reason="🔥 已过截止时间，先看看还能补上哪一步。";}
            else if(ratio<=1.5){level="critical";reason="🔥 扣掉课程和休息后，空档仅剩 "+multiple+" 倍工时，先做两分钟。";}
            else if(remaining<12*HOUR){level="critical";reason="🔥 距截止不到 12 小时，先留出一段时间。";}
            else if(remaining<=48*HOUR){level="soon";reason="⏳ 距截止约 "+Math.round(remaining/(double)HOUR)+" 小时，建议尽早安排。";}
            else if(ratio<=3){level="soon";reason="⏳ 能用的空档约为工时的 "+multiple+" 倍，建议先占个时段。";}
            else {level="normal";reason="截止前还有可用空档，可以按自己的节奏安排。";}
            result.put(t.getString("id"),new JSONObject().put("level",level).put("reason",reason)
                .put("free_min",free).put("slack_ratio",ratio).put("pred_min",predicted).put("risk",risk));
        }
        return result;
    }

    private static final class Availability {
        final long now;
        final ZoneId zone;
        final List<long[]> busy=new ArrayList<>();
        final long[] prefix;
        Availability(List<long[]> spans,long now,ZoneId zone) {
            this.now=now;
            this.zone=zone;
            spans.sort(Comparator.comparingLong(s->s[0]));
            for(long[] span:spans) {
                long[] last=busy.isEmpty()?null:busy.get(busy.size()-1);
                if(last==null||last[1]<span[0])busy.add(span.clone());
                else last[1]=Math.max(last[1],span[1]);
            }
            prefix=new long[busy.size()+1];
            for(int i=0;i<busy.size();i++)prefix[i+1]=prefix[i]+available(busy.get(i)[0],busy.get(i)[1],zone);
        }
        long freeUntil(long deadline) {
            if(deadline<=now)return 0;
            int lo=0,hi=busy.size();
            while(lo<hi) {
                int mid=(lo+hi)/2;
                if(busy.get(mid)[0]<deadline)lo=mid+1;else hi=mid;
            }
            long occupied=0;
            if(lo>0){
                long[] last=busy.get(lo-1);
                occupied=prefix[lo-1]+available(last[0],Math.min(deadline,last[1]),zone);
            }
            return Math.max(0,available(now,deadline,zone)-occupied);
        }
    }

    private static long onDay(LocalDate day,long start,long end,ZoneId zone) {
        long duration=0;
        for(int[] window:AVAILABLE) {
            long a=TaskIntelligence.at(day,window[0],zone), b=TaskIntelligence.at(day,window[1],zone);
            duration+=Math.max(0,Math.min(b,end)-Math.max(a,start));
        }
        return duration;
    }
    private static long available(long start,long end,ZoneId zone) {
        if(start>=end)return 0;
        LocalDate first=TaskIntelligence.day(start,zone), last=TaskIntelligence.day(end,zone);
        if(first.equals(last))return onDay(first,start,end,zone);
        long fullDays=ChronoUnit.DAYS.between(first,last)-1, daily=750*MIN;
        long total=onDay(first,start,end,zone)+onDay(last,start,end,zone)+fullDays*daily;
        ZoneRules rules=zone.getRules();
        if(fullDays>0&&!rules.isFixedOffset()) {
            Set<LocalDate> changed=new HashSet<>();
            ZoneOffsetTransition transition=rules.nextTransition(Instant.ofEpochMilli(start));
            while(transition!=null&&transition.getInstant().isBefore(Instant.ofEpochMilli(end))) {
                for(LocalDate day:new LocalDate[]{transition.getDateTimeBefore().toLocalDate(),transition.getDateTimeAfter().toLocalDate()}) {
                    if(day.isAfter(first)&&day.isBefore(last)&&changed.add(day))total+=onDay(day,start,end,zone)-daily;
                }
                transition=rules.nextTransition(transition.getInstant());
            }
        }
        return total;
    }
    public static boolean learn(JSONObject model, JSONObject task, ZoneId zone) throws Exception {
        if(task.optBoolean("external_blocked"))return false;
        if("estimated".equals(task.optString("duration_evidence"))){
            if("long".equals(task.optString("duration_feedback")))model.put("split_bias",ewma(model.optDouble("split_bias",0),-1));
            return false;
        }
        String type = task.optString("checkout_type");
        long start = task.optLong("started_at"), finish = task.optLong("completedAt"), plannedStart=task.optLong("start");
        double actual = task.optDouble("actual_duration_min",0), planned = task.optInt("duration");
        boolean settled=task.optBoolean("settled_total");
        if(settled)planned=task.optInt("family_plan_min",task.optInt("duration"));
        boolean reported="on_time_forgot".equals(type);
        boolean tracked=start>0;
        if(!tracked&&(settled||reported||"early".equals(type)&&task.optDouble("sample_confidence",0)==.6))start=plannedStart;
        double confidence=clip(task.optDouble("sample_confidence",reported?0:1),0,1);
        if(!Double.isFinite(confidence)||confidence==0)return false;
        if("split_tail".equals(type)&&task.optBoolean("underestimated")){
            model.put("underestimate_count",model.optInt("underestimate_count")+1)
                .put("split_bias",ewma(model.optDouble("split_bias",0),1));
        }
        if (!(reported || "early".equals(type) || "overtime".equals(type) || "split_tail".equals(type))
            || start <= 0 || !Double.isFinite(actual) || actual <= 0 || planned <= 0 || finish <= start) return false;
        double observedMinutes=actual;
        long usable = Math.min(finish,start+(long)(Math.min(actual,planned*2.5)*MIN));
        long interruption = TaskIntelligence.firstBoundary(start, usable, zone);
        if (!settled&&interruption == start) return false;
        if(!settled)actual = Math.min(actual, (interruption-start)/(double)MIN);
        if (actual < 1) return false;
        if(!"split_tail".equals(type))model.put("split_bias",model.optDouble("split_bias",0)*(1-.2*confidence));
        int energy=(int)clip(task.optInt("energy_at_start",7),1,10);
        double[] x = features(model, task, energy, start, zone);
        boolean scored=tracked&&!reported&&!"split_tail".equals(type)&&task.optLong("accumulated_min")==0&&interruption==usable;
        double forecast=scored?predict(model,task,energy,start,zone).getInt("mu"):planned;
        boolean earlier=reported&&task.optBoolean("sample_earlier");
        double residual = earlier ? -.12 : clip(actual/planned-1, -.35, 1.5);
        if ("split_tail".equals(type) && interruption==usable) residual=Math.max(.5,residual);
        double delayed=clip(task.optDouble("start_delay_min",(start-plannedStart)/(double)MIN)/5,0,1);
        JSONArray weights=model.getJSONArray("duration_weights");
        double prediction=clip(dot(weights,x),-.35,1.5), error=residual-prediction;
        if(!earlier||error<0)gradient(weights,x,residual,false,.06*confidence*(error<0?.5:1));
        if (tracked&&plannedStart>0) {
            gradient(model.getJSONArray("risk_weights"),x,delayed,true,.06*confidence);
            model.put("risk_effective_samples",model.optDouble("risk_effective_samples",0)+confidence);
        }
        double mean=model.optDouble("mean_error",0), variance=model.optDouble("residual_variance",.04);
        model.put("mean_error",mean+.2*confidence*(residual-mean))
            .put("residual_variance",variance+.2*confidence*(error*error-variance))
            .put("effective_samples",effectiveSamples(model)+confidence)
            .put("sample_count",model.optInt("sample_count")+1);
        if(scored){
            double initial=Math.pow((planned-observedMinutes)/observedMinutes,2);
            double trained=Math.pow((forecast-observedMinutes)/observedMinutes,2), rate=.2*confidence;
            double baseline=model.optDouble("timed_base_msre",initial);
            double learned=model.optDouble("timed_model_msre",trained);
            model.put("timed_base_msre",baseline+rate*(initial-baseline))
                .put("timed_model_msre",learned+rate*(trained-learned));
        }
        return true;
    }
    private static void gradient(JSONArray weights, double[] x, double target, boolean logistic,double rate) throws Exception {
        double score = dot(weights,x);
        double estimate = logistic ? 1/(1+Math.exp(-score)) : clip(score,-.35,1.5);
        for (int i=0; i<x.length; i++) {
            double old=weights.optDouble(i,0);
            weights.put(i,clip(old+rate*((target-estimate)*x[i]-.01*old),-4,4));
        }
    }
    public static void refit(JSONObject state, ZoneId zone) throws Exception {
        JSONObject model=state.getJSONObject("ml_state");
        JSONObject archived=model.optJSONObject("duration_archive");
        JSONObject baseline=archived==null?defaults():new JSONObject(archived.toString());
        for(String key:new String[]{"duration_weights","risk_weights","sample_count","mean_error","underestimate_count","split_bias","effective_samples","residual_variance"})
            model.put(key,baseline.get(key));
        model.put("risk_effective_samples",baseline.optDouble("risk_effective_samples",0));
        for(String key:new String[]{"timed_base_msre","timed_model_msre"}){
            if(baseline.has(key))model.put(key,baseline.get(key));else model.remove(key);
        }
        java.util.List<JSONObject> history=new java.util.ArrayList<>();
        JSONArray tasks=state.getJSONArray("tasks");
        for(int i=0;i<tasks.length();i++) history.add(tasks.getJSONObject(i));
        history.sort(java.util.Comparator.comparingLong(t->t.optLong("completedAt")));
        for(JSONObject task:history) learn(model, task, zone);
    }
    static void energy(JSONObject model,int energy,long when,ZoneId zone) throws Exception {
        JSONObject curve=model.getJSONObject("energy_curve");
        String slot=Integer.toString(minute(when,zone)/120);
        curve.put(slot,ewma(curve.optDouble(slot,energy),energy));
    }
    private static double[] armFeatures(int energy, int slot) {
        double angle=2*Math.PI*slot/12;
        return new double[]{1,(energy-5.5)/4.5,Math.sin(angle),Math.cos(angle)};
    }
    private static JSONObject checkedArm(JSONObject arms,String arm) {
        JSONObject stats=arms.optJSONObject(arm);
        if(!arms.has(arm))return null;
        JSONArray inverse=stats==null?null:stats.optJSONArray("inverse"), b=stats==null?null:stats.optJSONArray("b");
        if(inverse!=null&&inverse.length()==4&&b!=null&&b.length()==4){
            double[][] matrix=new double[4][4];
            boolean valid=true;
            for(int i=0;i<4&&valid;i++){
                JSONArray row=inverse.optJSONArray(i);
                valid=row!=null&&row.length()==4&&Double.isFinite(b.optDouble(i))&&Math.abs(b.optDouble(i))<=Integer.MAX_VALUE;
                if(valid)for(int k=0;k<4;k++){
                    matrix[i][k]=row.optDouble(k);
                    valid &= Double.isFinite(matrix[i][k])&&Math.abs(matrix[i][k])<=1.000001;
                }
            }
            double[][] factor=new double[4][4];
            for(int i=0;i<4&&valid;i++)for(int k=0;k<=i&&valid;k++){
                double sum=matrix[i][k];
                for(int c=0;c<k;c++)sum-=factor[i][c]*factor[k][c];
                valid=Double.isFinite(sum)&&Math.abs(matrix[i][k]-matrix[k][i])<1e-7&&(i!=k||sum>0);
                if(valid)factor[i][k]=i==k?Math.sqrt(sum):sum/factor[k][k];
            }
            if(valid)return stats;
        }
        arms.remove(arm);
        return null;
    }
    private static double[] project(JSONObject stats,double[] x) {
        double[] p=new double[x.length];
        JSONArray inv=stats==null?null:stats.optJSONArray("inverse");
        for(int i=0;i<x.length;i++) for(int j=0;j<x.length;j++)
            p[i]+=(inv==null?(i==j?1:0):inv.optJSONArray(i).optDouble(j,0))*x[j];
        return p;
    }
    private static double product(double[] a,double[] b) {
        double out=0;
        for(int i=0;i<a.length;i++) out+=a[i]*b[i];
        return out;
    }
    static String recommend(JSONObject model,int energy,int slot,boolean hasTodo,boolean hasCapsule) throws Exception {
        JSONObject arms=model.getJSONObject("linucb");
        if (arms.optInt("count")<20) return energy<=4?"pure_rest":energy>=7&&hasTodo?"micro_todo":hasCapsule?"capsule":"pure_rest";
        String best="pure_rest";double high=-Double.MAX_VALUE;
        double[] x=armFeatures(energy,slot);
        for(String arm:ARMS) {
            if ("micro_todo".equals(arm)&&!hasTodo || "capsule".equals(arm)&&!hasCapsule) continue;
            JSONObject stats=checkedArm(arms,arm);
            double[] p=project(stats,x);
            double score=dot(stats==null?null:stats.optJSONArray("b"),p)+.55*Math.sqrt(Math.max(0,product(x,p)));
            if(score>high){high=score;best=arm;}
        }
        return best;
    }
    static void reward(JSONObject model,String arm,int energy,int slot,int reward) throws Exception {
        if (!java.util.Arrays.asList(ARMS).contains(arm)) throw new IllegalArgumentException("推荐已失效");
        JSONObject arms=model.getJSONObject("linucb"),stats=checkedArm(arms,arm);
        double[] x=armFeatures(energy,slot),p=project(stats,x);
        double denominator=1+product(x,p);
        if(!Double.isFinite(denominator)||denominator<=0){
            arms.remove(arm);
            stats=null;
            p=x;
            denominator=1+product(x,x);
        }
        JSONArray old=stats==null?null:stats.getJSONArray("inverse"), next=new JSONArray();
        JSONArray b=stats==null?new JSONArray():stats.getJSONArray("b");
        for(int i=0;i<x.length;i++) {
            JSONArray row=new JSONArray();
            for(int j=0;j<x.length;j++) row.put((old==null?(i==j?1:0):old.getJSONArray(i).getDouble(j))-p[i]*p[j]/denominator);
            next.put(row);
            b.put(i,b.optDouble(i,0)+x[i]*reward);
        }
        arms.put(arm,new JSONObject().put("inverse",next).put("b",b)).put("count",arms.optInt("count")+1);
    }
    static void reviewFeedback(JSONObject model,String reason,boolean good,double[] values) throws Exception {
        JSONArray w=model.getJSONArray("review_weights");
        int feature="tired".equals(reason)?1:"far".equals(reason)?2:3;
        if(good){
            if(values==null)return;
            feature=0;
            for(int i=1;i<REVIEW_DEFAULT.length;i++)if(values[i]>values[feature])feature=i;
        }
        w.put(feature,clip(w.optDouble(feature,REVIEW_DEFAULT[feature])+(good?.25:.7),.5,8));
    }
    static double reviewScore(JSONObject model,double[] values) { return dot(model.optJSONArray("review_weights"),values); }
    static int tailMinutes(JSONObject model,int planned) {
        double extra=clip((model.optInt("sample_count")-19)/20d,0,1)*model.optDouble("split_bias",0)*.15;
        return Math.max(30,(int)Math.ceil(planned*(.5+extra)));
    }
    private LocalMlEngine() {}
}
