package cn.shunshi.personal;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class AiSkillRouter {
    private static final DateTimeFormatter STAMP=DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm",Locale.ROOT);
    private static final class Skill {
        final String id, prompt;
        final Pattern extras;
        Skill(String id,String keywords,String prompt){
            this.id=id;this.extras=keywords==null?null:Pattern.compile(keywords);this.prompt=prompt;
        }
        boolean needsContext(String text){return extras!=null&&extras.matcher(text).find();}
    }
    private static final Skill[] SKILLS={
        new Skill("schedule_ops",null,
            "create_task {title,kind:fixed|flex,duration?,start?,end?,deadline?,location?,note?,outdoor?,water_friendly?}；update_task {task_id,变更字段}。只改 adjustable 项，拆段先改后增。水课须完整容纳 water_friendly 任务。set_course_focus {task_id或repeat_id,focus_level:water|hard}；delete_task/cancel_course {task_id}；save_quota_goal {title,total_count,duration,weekday_window,weekend_window,outdoor?,max_per_day?,deadline?,avoid_rain?,goal_id?}，窗口 HH:mm-HH:mm，日期用当地 YYYY-MM-DDTHH:mm。新建先查 open_todos，遇相似标题先问。"),
        new Skill("state_life",null,
            "仅按用户明确请求建议 set_energy {value:1到10整数}、set_mode {mode:normal|exam|rest}、emergency {reason,task_id?}（当前已开始的弹性任务才带 id）、block_task {task_id,minutes:5|30|60}（5表示下个空档）、set_alarm {hour,minute,label?}。只有明确给出或能由 local_now 换算的闹钟时刻才建议。勿把情绪擅自写成精力反馈。"),
        new Skill("review_study","复习|刷题|考试复盘|艾宾浩斯|绑定|解绑|配套|关联模板|温习|错题",
            "只有明确要求拆解复习才用 create_review {pieces:[{kind:concept|quiz|mistakes,title,duration:5至60,starter_2min?}]}，三类各一；本地排到 1/2/4/7 天。对已有配套仅用 bind_template 或 unbind_template {task_id}，不得猜 id。"),
        new Skill("reward_content","兑换|商店|代币|决心|语录|rss|胶囊|黑话|别名|记住.{0,15}(叫|意思|是)|奖励|收藏",
            "仅按用户明确同意建议 redeem {item_id}、save_quote {text}、fetch_capsules {}、save_slang {term,meaning}、save_location_alias {alias,canonical}。胶囊兴趣用 set_capsule_topics {topics:[...]}，至多12项每项30字，空数组清除。使用真实商品 id 和用户给出的释义或楼栋，勿自动猜测并绑定。"),
        new Skill("casual_companion","夸夸|夸我|里程碑|聊聊|你好|谢谢",
            "轻松回应；根据今日里程碑夸奖，信息不足时诚实回应。纯闲聊无需动作。")
    };
    // Keywords limit only extra context. They do not select capabilities or authorize actions.
    private static Set<String> optionalContext(JSONObject payload){
        String text=payload.optString("text").toLowerCase(Locale.ROOT);
        Set<String> selected=new LinkedHashSet<>();
        for(Skill skill:SKILLS)if(skill.needsContext(text))selected.add(skill.id);
        if(text.matches("(?s).*(那个|刚才|上一|改一下|再来|就这么|按这个|改成|刚说|再调).{0,24}")){
            JSONArray history=payload.optJSONArray("history");
            if(history!=null)for(int i=history.length()-1;i>=Math.max(0,history.length()-8);i--){
                JSONObject row=history.optJSONObject(i);
                if(row==null||!"user".equals(row.optString("role")))continue;
                String prior=row.optString("content").toLowerCase(Locale.ROOT);
                for(Skill skill:SKILLS)if(skill.needsContext(prior))selected.add(skill.id);
                break;
            }
        }
        return selected;
    }
    static final String MEMORY_RULES="未知必问：以当前输入、日程及 location_aliases、user_preferences、slang_dict、known_buildings 判断地点、时间与术语。缺信息或冲突须追问，勿猜测或写入模糊地点。孤立房号不能证明楼栋。已有同类活动楼栋规律时沿用，输出「标准楼栋 房间号」，无需重复追问。";
    static String prompt(){
        StringBuilder result=new StringBuilder("你是顺时管家。以 local_now、open_todos、upcoming_schedule、completed_today 为准。dialogue_history 供理解上下文，执行结果只认 operation_history。更正或答复后出待选 JSON {reply,actions:[{type,summary,params}]}。单日停课用 cancel_course。缺资料用 {clarification:问题}。勿冒充回执。闲聊用自然中文。");
        result.append(MEMORY_RULES);
        result.append(" 习惯和简称直接出 save_preference / save_slang 确认卡。偏好写“课程地点：课程 → 楼栋”，不可绑定孤立房号，日程保留教室号。无用户用时则省略 duration 和推测的 end，只建议 start；明确用时照录。priority 为1至3。");
        for(Skill skill:SKILLS)result.append("\n").append(skill.prompt);
        result.append(" 参考 free_slots、local_priors、energy_curve，硬锚用 mu_min+sigma_min。避拥堵和红线，守截止及 breakMinutes。今日正在上课或明确补记可用原时段。只改资料不传时间；整组 update_task {repeat_id,title?,location?,note?}。save_preference {text}。校园点 add_campus_place {name}、search_poi {name,keyword?}、delete_campus_place {name}。跨楼查 campus_routes 留前后通勤，晴用 ebike_min、雨雪用 walk_min。刷新 refresh_campus_routes {}。create_task 可给 starter_2min。");
        return result.toString();
    }
    private static String stamp(long ms,ZoneId zone){return STAMP.format(Instant.ofEpochMilli(ms).atZone(zone));}
    private static boolean unlocked(JSONObject task){return !task.optBoolean("done")&&!task.optBoolean("cancelled");}
    private static JSONObject snapshot(JSONObject task,ZoneId zone,boolean schedule)throws Exception{
        JSONObject row=new JSONObject().put("id",task.getString("id")).put("title",task.getString("title"));
        long start=task.optLong("start");
        if(start>0)row.put("start",stamp(start,zone)).put("end",stamp(TaskIntelligence.end(task),zone));
        if(!task.isNull("quota_goal_id"))row.put("quota_goal_id",task.getString("quota_goal_id"));
        if(schedule){
            row.put("kind",task.optString("kind")).put("location",task.isNull("location")?"":task.optString("location"));
            if("fixed".equals(task.optString("kind"))){
                row.put("focus_level",task.optBoolean("water_friendly")?"water":task.opt("focus_level"));
                if(!task.isNull("repeatId"))row.put("repeat_id",task.getString("repeatId"));
            }else{
                row.put("duration",task.optInt("duration")).put("water_friendly",task.optBoolean("water_friendly"));
                if(task.optLong("deadline")>0)row.put("deadline",stamp(task.getLong("deadline"),zone));
            }
        }
        return row;
    }
    static void prepare(JSONObject payload,JSONObject state,long now,ZoneId zone)throws Exception{
        payload.remove("chat_repair");
        payload.put("history",recentHistory(payload.optJSONArray("history"),now,zone));
        attachOperations(payload,state,now,zone);
        Set<String> chosen=optionalContext(payload);
        for(String key:new String[]{"upcoming_schedule","open_todos","milestones","life","review","reward","school_prefix"})payload.remove(key);
        payload.put("local_now",stamp(now,zone));
        attachTimeline(payload,state,now,zone);
        attachPredictions(payload,state,now,zone,null);
        attachRoutes(payload,state,now);
        prepareMemory(payload,state);
        JSONObject meta=state.getJSONObject("meta");
        payload.put("free_slots",ActionExecutor.freeSlots(state,now,zone))
            .put("breakMinutes",Math.max(10,state.getJSONObject("prefs").optInt("breakMinutes",10)));
        payload.put("capsule_topics",state.getJSONObject("capsules").getJSONArray("topics"));
        List<JSONObject> rows=TaskIntelligence.tasks(state);
        long today=TaskIntelligence.at(TaskIntelligence.day(now,zone),0,zone);
        List<JSONObject> completed=new java.util.ArrayList<>();
        for(JSONObject task:rows){
            long at=task.optLong("completedAt");
            if(task.optBoolean("done")&&!task.optBoolean("cancelled")&&!"continued".equals(task.optString("checkout_type"))
                &&at>=today&&at<=now)completed.add(task);
        }
        completed.sort(Comparator.comparingLong((JSONObject task)->task.optLong("completedAt")).reversed());
        JSONArray finished=new JSONArray();
        for(int i=0;i<Math.min(20,completed.size());i++){
            JSONObject task=completed.get(i);
            finished.put(new JSONObject().put("id",task.getString("id")).put("title",task.getString("title"))
                .put("completed_at",stamp(task.getLong("completedAt"),zone)));
        }
        payload.put("completed_today",finished).put("completed_today_total",completed.size()).put("has_more",completed.size()>finished.length());
        rows.sort(Comparator.comparingLong(task->task.optLong("start")));
        attachSchedule(payload,state,rows,now,zone);
        {
            JSONObject life=new JSONObject().put("meta",new JSONObject().put("energy",meta.optInt("energy")).put("mode",meta.optString("mode")));
            JSONArray soon=new JSONArray();
            for(JSONObject task:rows){
                long start=task.optLong("start");
                if(!unlocked(task)||!TaskIntelligence.open(task)||start<=0&&task.optLong("started_at")<=0)continue;
                if(start<=now&&(TaskIntelligence.end(task)>now||task.optLong("started_at")>0)||TaskIntelligence.due(task,now)
                    &&TaskIntelligence.day(start,zone).equals(TaskIntelligence.day(now,zone)))
                    soon.put(snapshot(task,zone,false).put("kind",task.optString("kind")).put("status","active_or_due"));
            }
            for(JSONObject task:rows)if(unlocked(task)&&TaskIntelligence.open(task)&&task.optLong("start")>now){
                soon.put(snapshot(task,zone,false).put("kind",task.optString("kind")).put("status","next"));break;
            }
            payload.put("life",life.put("tasks",soon));
        }
        if(chosen.contains("review_study")){
            String query=reviewQuery(payload);
            JSONArray list=new JSONArray(), templates=new JSONArray();
            Set<String> topics=new LinkedHashSet<>();
            for(JSONObject task:rows)if(unlocked(task)&&(matches(query,task.optString("title"))||matches(query,task.optString("topic_tag")))){
                list.put(snapshot(task,zone,false).put("topic_tag",task.opt("topic_tag")).put("topic_role",task.opt("topic_role")));
                if(!task.isNull("topic_tag"))topics.add(task.optString("topic_tag"));
                if(list.length()>=12)break;
            }
            JSONArray source=state.getJSONArray("chain_templates");
            for(int i=0;i<source.length()&&templates.length()<8;i++){
                JSONObject row=source.getJSONObject(i);
                String tag=row.optString("topic_tag");
                if(topics.contains(tag)||matches(query,tag)){
                    JSONArray items=new JSONArray(), all=row.getJSONArray("items");
                    for(int k=0;k<all.length();k++){
                        JSONObject item=all.getJSONObject(k);
                        if(!item.optBoolean("disabled"))items.put(new JSONObject().put("title",item.optString("title")).put("role",item.optString("role")));
                    }
                    templates.put(new JSONObject().put("topic_tag",tag).put("items",items).put("disabled",row.optBoolean("disabled")));
                }
            }
            payload.put("review",new JSONObject().put("related_tasks",list).put("templates",templates));
        }
        if(chosen.contains("reward_content")){
            JSONArray items=new JSONArray(), shops=state.getJSONArray("shop_items");
            for(int i=0;i<shops.length();i++){
                JSONObject row=shops.getJSONObject(i);
                items.put(new JSONObject().put("id",row.optString("id")).put("name",row.optString("name")).put("cost",row.optInt("cost")));
            }
            JSONObject aliases=state.getJSONObject("location_aliases"), matching=new JSONObject();
            for(java.util.Iterator<String> i=aliases.keys();i.hasNext()&&matching.length()<12;){
                String key=i.next();
                if(matches(LocationRules.key(payload.optString("text")),key))matching.put(key,aliases.getString(key));
            }
            payload.put("reward",new JSONObject().put("shop_items",items).put("tokens",meta.optInt("tokens")).put("location_aliases",matching));
        }
        if(chosen.contains("casual_companion")){
            payload.put("milestones",new JSONObject().put("streak_days",meta.optInt("streak_days")).put("completed_today",completed.size()));
        }
    }
    private static void attachRoutes(JSONObject payload,JSONObject state,long now)throws Exception{
        JSONObject graph=state.getJSONObject("campus_graph");
        JSONArray nodes=graph.getJSONArray("nodes");
        String query=payload.optString("text");
        boolean relevant=query.matches("(?s).*(地点|路线|通勤|距离|步行|骑行|骑车|电瓶车|多远|校区|校内|楼栋|怎么走|排|移|挪|改|调整|开始|下课|整理|补记|新建|明天|今晚).*");
        JSONObject names=new JSONObject();
        for(int i=0;i<nodes.length();i++){
            JSONObject node=nodes.getJSONObject(i);
            String name=LocationRules.localName(node.getString("name"),graph);
            names.put(node.getString("id"),name);
            relevant|=!name.isEmpty()&&query.contains(name);
        }
        payload.remove("campus_routes");
        if(!relevant)return;
        JSONArray summary=new JSONArray(),rows=graph.optJSONArray("routes");
        for(int pass=0;pass<2;pass++)for(int i=0;rows!=null&&i<rows.length()&&summary.length()<24;i++){
            JSONObject r=rows.getJSONObject(i);
            String a=names.optString(r.optString("from")),b=names.optString(r.optString("to"));
            if(a.isEmpty()||b.isEmpty()||(query.contains(a)||query.contains(b))!=(pass==0))continue;
            JSONObject item=new JSONObject().put("from",a).put("to",b);
            for(String mode:new String[]{"walk","ebike"})for(String suffix:new String[]{"_m","_min","_source"}){
                String key=mode+suffix;if(r.has(key))item.put(key,r.get(key));
            }
            summary.put(item);
        }
        JSONArray edges=graph.getJSONArray("edges");
        for(int i=0;i<edges.length()&&summary.length()<24;i++){
            JSONObject e=edges.getJSONObject(i);
            String from=e.getString("from"),to=e.getString("to");
            if(CampusRules.routeRecord(graph,from,to)!=null)continue;
            summary.put(new JSONObject().put("from",names.optString(from)).put("to",names.optString(to))
                .put("walk_min",e.optInt("walk_min")).put("ebike_min",e.optInt("ebike_min"))
                .put("walk_source","local_est").put("ebike_source","local_est"));
        }
        payload.put("campus_routes",summary).put("travel_mode",CampusRules.badWeather(state,now)?"walk":"ebike");
    }
    static JSONArray recentHistory(JSONArray input,long now,ZoneId zone)throws Exception{
        JSONArray result=new JSONArray();
        if(input==null)return result;
        JSONObject pendingUser=null;
        for(int i=0;i<input.length();i++){
            JSONObject turn=input.optJSONObject(i);
            if(turn==null||!"text".equals(turn.optString("type","text"))||turn.optBoolean("failed")||!(turn.opt("at") instanceof Number)||!(turn.opt("content") instanceof String)){
                pendingUser=null;continue;
            }
            long at=turn.optLong("at");
            String role=turn.optString("role"), text=turn.getString("content").trim();
            if("assistant".equals(role))text=stripReplyMarkers(text);
            boolean clarification="assistant".equals(role)&&(turn.optBoolean("clarification")||hasClarificationPrefix(text));
            if("assistant".equals(role))text=stripClarificationPrefix(text);
            if("assistant".equals(role)&&"未收到可读正文，请重试。".equals(text)){pendingUser=null;continue;}
            if(at<=0||at>now||at<now-120*TaskRules.MINUTE||text.isEmpty()){pendingUser=null;continue;}
            int end=text.offsetByCodePoints(0,Math.min(400,text.codePointCount(0,text.length())));
            JSONObject row=new JSONObject().put("role",role).put("at",at).put("turn_id",turn.optString("turn_id"))
                .put("content",text.substring(0,end));
            if(clarification)row.put("clarification",true);
            if("user".equals(role)){pendingUser=row;continue;}
            if("assistant".equals(role)&&pendingUser!=null&&pendingUser.getString("turn_id").equals(row.getString("turn_id"))&&at>=pendingUser.getLong("at")){
                if(result.length()==8){result.remove(0);result.remove(0);}
                result.put(pendingUser).put(row);
            }
            pendingUser=null;
        }
        return result;
    }
    private static final Pattern REPLY_MARKERS=Pattern.compile(
        "(?im)\\[[0-2]\\d:[0-5]\\d\\][ \\t]*|[\\[【]\\s*用户已(?:确认执行|忽略该建议)[^\\]】\\r\\n]*(?:[\\]】]|$)");
    static String stripReplyMarkers(String text){return REPLY_MARKERS.matcher(text).replaceAll("").trim();}
    private static final Pattern CLARIFICATION_PREFIX=Pattern.compile(
        "(?im)^[\\t ]*(?:[-*]\\s+)?[\"'\\x60*]*(?:clarification|clarifying_question)[\"'\\x60*]*\\s*[:：]\\s*[\\x60*]*");
    static boolean hasClarificationPrefix(String text){return CLARIFICATION_PREFIX.matcher(text).find();}
    static String stripClarificationPrefix(String text){return CLARIFICATION_PREFIX.matcher(text).replaceAll("").trim();}

    private static final Pattern DATED_CANCELLATION=Pattern.compile(
        "^(?:请(?:帮我)?\\s*)?(?:(取消|停掉)\\s*)?(今天|今日|明天|明日|后天|\\d{1,2}月\\d{1,2}[日号]|\\d{4}-\\d{2}-\\d{2})(?:的|\\s)*(.+?)(?:这[节次])?(不用上(?:了)?|不上了|停课(?:了)?|取消(?:了)?)?$");
    private static final Pattern SINGLE_SCOPE=Pattern.compile("^(?:只|就|确认)?(?:取消|停掉|停课)?(?:这|那)(?:一)?[次节](?:就好|即可)?[。！!\\s]*$");

    // Only complete, unambiguous commands may bypass the provider. Still require confirmation.
    static JSONObject localSuggestion(String raw)throws Exception{
        String text=raw.trim().replaceFirst("[。！!]+$","");
        java.util.regex.Matcher energy=java.util.regex.Pattern.compile("(?:把)?精力(?:调到|改为|设为)? *([1-9]|10)分?").matcher(text);
        java.util.regex.Matcher mode=java.util.regex.Pattern.compile("(?:切换到|切换|开启|进入)(常规|考试周|纯休养)(?:模式)?").matcher(text);
        java.util.regex.Matcher alarm=java.util.regex.Pattern.compile("(?:设|设置|定)(?:一个)? *([01]?[0-9]|2[0-3])[:：]([0-5][0-9]) *的?闹钟").matcher(text);
        JSONObject p=new JSONObject();
        String type,summary;
        if(energy.matches()){
            type="set_energy";p.put("value",Integer.parseInt(energy.group(1)));summary="精力调到 "+energy.group(1)+" 分";
        }else if(mode.matches()){
            type="set_mode";String name=mode.group(1);
            p.put("mode","常规".equals(name)?"normal":"考试周".equals(name)?"exam":"rest");summary="切换到"+name+"模式";
        }else if(alarm.matches()){
            type="set_alarm";p.put("hour",Integer.parseInt(alarm.group(1))).put("minute",Integer.parseInt(alarm.group(2))).put("label","顺时提醒");
            summary="打开系统闹钟设置 "+alarm.group(1)+":"+alarm.group(2);
        }else return memorySuggestion(raw);
        return new JSONObject().put("reply","已在本机识别，确认后再执行。").put("actions",new JSONArray().put(
            new JSONObject().put("type",type).put("summary",summary).put("params",p)));
    }
    static JSONObject memorySuggestion(String raw)throws Exception{
        String text=raw.trim().replaceFirst("[。！!]+$","");
        if(text.contains("？")||text.contains("?")||text.length()>80)return null;
        java.util.regex.Matcher slang=java.util.regex.Pattern.compile("^(?:我说的|我们说的)?([a-zA-Z0-9一-龥]{2,12})(?:就是指|就是|是指|指的是)([a-zA-Z0-9一-龥]{2,30})$").matcher(text);
        java.util.regex.Matcher room=java.util.regex.Pattern.compile("^(.{2,25}?)\\s*[A-Za-z]?[0-9]{2,4}(?:室|教室)?\\s*在\\s*(.{2,28}(?:楼|学院|中心|馆|座))$").matcher(text);
        JSONObject params=new JSONObject();String type,summary;
        if(room.matches()){
            type="save_preference";summary="记住课程所在楼栋";
            params.put("text","课程地点："+room.group(1).trim()+" → "+room.group(2).trim());
        }else if(slang.matches()){
            type="save_slang";summary="记住这个简称";params.put("term",slang.group(1)).put("meaning",slang.group(2));
        }else if(text.matches("^我(?:通常|习惯|更喜欢|比较喜欢|一般会|总是).{2,65}$")&&!text.matches(".*[，,；;].*(帮我|安排|创建|修改).*")){
            type="save_preference";summary="记住这个习惯";params.put("text",text);
        }else return null;
        return new JSONObject().put("reply","可以把这条规律留下，下次安排时参考。").put("actions",new JSONArray().put(
            new JSONObject().put("type",type).put("summary",summary).put("params",params)));
    }
    static JSONObject singleCourseCancellation(JSONObject payload,long now,ZoneId zone)throws Exception{
        String text=payload.optString("text").trim();
        String request=text;
        long requestedAt=now;
        JSONArray history=payload.optJSONArray("history");
        boolean single=SINGLE_SCOPE.matcher(text).matches();
        boolean assent=text.matches("(?:可以|是(?:的)?|好(?:的|啊|呀)?|行|同意|确认)[。！!，,\\s]*");
        if(history!=null&&history.length()>=2&&(single||assent)){
            JSONObject question=history.getJSONObject(history.length()-1);
            JSONObject original=history.getJSONObject(history.length()-2);
            String previous=question.getString("content");
            boolean cancellationQuestion=previous.matches("(?s).*(?:取消|停课|不用上).*[？?]$");
            boolean asksAboutOne=previous.matches("(?s).*(?:取消|停课).*(?:这一次|这节|本次).*[？?]$")
                &&!previous.matches("(?s).*(?:还是|或者|或是|以后|每周|保留|不取消|不停课).*");
            if(cancellationQuestion&&(single||asksAboutOne)){
                request=original.getString("content");
                requestedAt=original.getLong("at");
            }
        }
        String normalized=java.text.Normalizer.normalize(request,java.text.Normalizer.Form.NFKC).trim().replaceAll("[。！!]+$","");
        java.util.regex.Matcher match=DATED_CANCELLATION.matcher(normalized);
        if(!match.matches()||match.group(1)==null&&match.group(4)==null)return null;
        String courseName=match.group(3).trim();
        if(courseName.matches("(?s).*(?:以后|每周|全部|所有|和|以及|[，,、。；;？?!！]).*"))return null;
        String target=courseKey(courseName);
        if(target.length()<2)return null;
        java.time.LocalDate day=courseDate(match.group(2),TaskIntelligence.day(requestedAt,zone));
        if(day==null)return null;
        JSONArray courses=payload.optJSONArray("upcoming_schedule");
        if(courses==null)return null;
        JSONObject selected=null, exact=null;
        int matches=0, exactMatches=0;
        for(int i=0;i<courses.length();i++){
            JSONObject course=courses.getJSONObject(i);
            String start=course.optString("start");
            if(!start.startsWith(day+"T")||!course.optBoolean("adjustable"))continue;
            String title=courseKey(course.getString("title"));
            if(title.equals(target)){exact=course;exactMatches++;}
            if(title.contains(target)){selected=course;matches++;}
        }
        if(exactMatches==1)selected=exact;
        else if(matches!=1)return null;
        String start=selected.getString("start"),end=selected.getString("end");
        String summary="仅取消 "+start.replace('T',' ')+"–"+end.substring(11)+" 的「"+selected.getString("title")+"」";
        JSONObject action=new JSONObject().put("type","cancel_course").put("summary",summary)
            .put("params",new JSONObject().put("task_id",selected.getString("id")));
        return new JSONObject().put("reply","请确认取消这一次课程。").put("actions",new JSONArray().put(action));
    }

    private static String courseKey(String text){
        return java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
            .replaceAll("[\\s\\p{P}&&[^#]]+","").replaceFirst("(?:课程|课)$","");
    }
    private static java.time.LocalDate courseDate(String date,java.time.LocalDate reference){
        switch(date){
            case "今天":case "今日":return reference;
            case "明天":case "明日":return reference.plusDays(1);
            case "后天":return reference.plusDays(2);
            default:
                try{
                    if(date.contains("-"))return java.time.LocalDate.parse(date);
                    String[] parts=date.split("[月日号]");
                    java.time.LocalDate day=reference.withDayOfYear(1).withMonth(Integer.parseInt(parts[0])).withDayOfMonth(Integer.parseInt(parts[1]));
                    return day.isBefore(reference)?day.plusYears(1):day;
                }catch(java.time.DateTimeException invalid){return null;}
        }
    }
    static boolean acceptsProposal(String text){
        return text.trim().matches("(?:可以|是(?:的)?|好(?:的|啊|呀)?|行|同意|确认|就这么办|按这个来|排进去)[。！!，,\\s]*");
    }
    static boolean expectsOperation(JSONObject payload){
        String text=payload.optString("text").trim();
        if(text.matches("(?s).*(?:搞错了[，,\\s]*(?:应该)?是|改成|改为|改到)\\s*[^？?]{1,100}[。！!]?")
            ||text.matches("(?:排进去|让我确认|你还没写|你(?:好像)?还没排)[。！!\\s]*"))return true;
        if(!acceptsProposal(text))return false;
        JSONArray history=payload.optJSONArray("history");
        JSONObject previous=history==null?null:history.optJSONObject(history.length()-1);
        String prior=previous==null?"":previous.optString("content");
        return prior.matches("(?s).*(?:排进|安排|任务|日程|备注|时段|教室|地点|截止).*(?:可以|确认|好吗|要不要|是否|吗[？?]|拟议|建议).*");
    }
    static boolean needsNotes(JSONObject payload){
        return expectsOperation(payload)||payload.optString("text").matches("(?s).*(备注|教室|地点|地址).*");
    }
    private static void attachOperations(JSONObject payload,JSONObject state,long now,ZoneId zone)throws Exception{
        JSONArray operations=new JSONArray(), messages=state.getJSONArray("chat_messages");
        for(int i=messages.length()-1;i>=0&&operations.length()<4;i--){
            JSONObject message=messages.optJSONObject(i);
            if(message==null||!"ai".equals(message.optString("role")))continue;
            long at=message.optLong("actions_at",message.optLong("at"));
            if(at<=0||at>now||at<now-120*TaskRules.MINUTE)continue;
            JSONArray actions=message.optJSONArray("actions");
            String status=message.optInt("actions_applied")>0?"applied":message.optBoolean("actions_ignored")?"ignored":
                actions!=null&&actions.length()>0?"pending":"";
            if(status.isEmpty())continue;
            JSONObject event=new JSONObject().put("status",status).put("at",stamp(at,zone));
            if("applied".equals(status)){
                event.put("count",message.optInt("actions_applied"));
                JSONArray summaries=message.optJSONArray("actions_applied_summaries");
                if(summaries!=null)event.put("summaries",summaries);
            }
            operations.put(event);
        }
        payload.put("operation_history",operations);
    }
    private static void attachSchedule(JSONObject payload,JSONObject state,List<JSONObject> rows,long now,ZoneId zone)throws Exception{
        JSONArray courses=new JSONArray(),todos=new JSONArray();
        boolean includeNotes="chat".equals(payload.optString("action"))&&needsNotes(payload);
        long until=Instant.ofEpochMilli(now).atZone(zone).plusDays(7).toInstant().toEpochMilli();
        for(JSONObject task:rows){
            if(!unlocked(task))continue;
            long start=task.optLong("start"),end=TaskIntelligence.end(task);
            JSONObject data=snapshot(task,zone,true);
            if(includeNotes)data.put("note",task.isNull("note")?"":task.optString("note"));
            if("fixed".equals(task.optString("kind"))){
                if(start>0&&start<until&&(end>now||TaskIntelligence.day(start,zone).equals(TaskIntelligence.day(now,zone))))
                    courses.put(data.put("adjustable",TaskIntelligence.open(task)&&(!QuotaGoals.isSession(task)||QuotaGoals.movable(task,now))));
            }else if("flex".equals(task.optString("kind"))){
                todos.put(data.put("adjustable",TaskIntelligence.open(task)&&(!QuotaGoals.isSession(task)||QuotaGoals.movable(task,now)))
                    .put("outdoor",task.optBoolean("outdoor")).put("priority",task.optInt("priority",2))
                    .put("started",task.optLong("started_at")>0));
            }
        }
        payload.put("upcoming_schedule",courses).put("open_todos",todos)
            .put("school_prefix",state.getJSONObject("campus_graph").optString("school_prefix"));
     
    }
    private static void attachTimeline(JSONObject payload,JSONObject state,long now,ZoneId zone)throws Exception{
        payload.put("manual_slot_prefs",LocalMlEngine.manualSlotPrefs(state.getJSONObject("ml_state")));
        payload.remove("timeline_receipt");
        JSONArray chat=state.getJSONArray("chat_messages");
        for(int i=chat.length()-1;i>=0;i--){
            JSONObject row=chat.optJSONObject(i);
            if(row==null||!"timeline_receipt".equals(row.optString("type")))continue;
            long at=row.optLong("at");
            if(at>0&&at<=now&&TaskIntelligence.day(at,zone).equals(TaskIntelligence.day(now,zone)))
                payload.put("timeline_receipt","["+stamp(at,zone).substring(11)+"] "+row.optString("text"));
            break;
        }
    }
    static void preparePlan(JSONObject payload,JSONObject state,long now,ZoneId zone)throws Exception{
        Set<String> wanted=new java.util.HashSet<>(),candidates=new java.util.HashSet<>();
        JSONArray tasks=payload.getJSONArray("tasks"),fresh=new JSONArray(),busy=new JSONArray();
        for(int i=0;i<tasks.length();i++)wanted.add(tasks.getJSONObject(i).getString("id"));
        List<JSONObject> rows=TaskIntelligence.tasks(state);
        rows.sort(Comparator.comparingLong(row->row.optLong("start")));
        long until=Instant.ofEpochMilli(now).atZone(zone).plusDays(7).toInstant().toEpochMilli();
        for(JSONObject row:rows){
            String id=row.getString("id");
            long start=row.optLong("start"),end=TaskIntelligence.end(row),deadline=row.optLong("deadline");
            if(wanted.contains(id)&&unlocked(row)&&TaskIntelligence.open(row)&&"flex".equals(row.optString("kind"))
                &&!QuotaGoals.isSession(row)&&row.optLong("started_at")==0&&(start==0||start>now)){
                candidates.add(id);
                fresh.put(new JSONObject().put("id",id).put("title",row.getString("title")).put("duration_minutes",row.optInt("duration"))
                    .put("priority",row.optInt("priority",2)).put("created_at",row.optLong("createdAt"))
                    .put("start",start>0?Instant.ofEpochMilli(start).toString():JSONObject.NULL)
                    .put("end",start>0?Instant.ofEpochMilli(end).toString():JSONObject.NULL)
                    .put("deadline",deadline>0?Instant.ofEpochMilli(deadline).toString():JSONObject.NULL));
            }
            if(busy.length()<100&&!candidates.contains(id)&&unlocked(row)&&TaskIntelligence.open(row)&&start>0&&end>now&&start<until)
                busy.put(new JSONObject().put("start",Instant.ofEpochMilli(start).toString()).put("end",Instant.ofEpochMilli(end).toString()));
            long protectedFrom=row.optLong("protected_from",row.optLong("completedAt")),protectedUntil=row.optLong("protected_until");
            if(busy.length()<100&&protectedFrom>0&&protectedUntil>now)
                busy.put(new JSONObject().put("start",Instant.ofEpochMilli(protectedFrom).toString()).put("end",Instant.ofEpochMilli(protectedUntil).toString()));
        }
        JSONObject prefs=state.getJSONObject("prefs");
        payload.put("available",new JSONObject().put("start",prefs.getString("start")).put("end",prefs.getString("end"))
            .put("break_minutes",Math.max(10,prefs.optInt("breakMinutes",10))));
        payload.put("tasks",fresh).put("busy",busy).put("free_slots",ActionExecutor.freeSlots(state,now,zone))
            .put("now",Instant.ofEpochMilli(now).toString());
        attachSchedule(payload,state,rows,now,zone);
        attachTimeline(payload,state,now,zone);
        attachPredictions(payload,state,now,zone,candidates);
    }
    private static void attachPredictions(JSONObject payload,JSONObject state,long now,ZoneId zone,Set<String> candidates)throws Exception{
        JSONObject urgency=LocalMlEngine.deadlineUrgencies(state,now,zone);
        JSONObject estimates=LocalMlEngine.taskEstimates(state,now,zone,candidates);
        JSONArray priors=new JSONArray();
        for(JSONObject task:TaskIntelligence.tasks(state)){
            if(!unlocked(task)||!"flex".equals(task.optString("kind")))continue;
            String id=task.getString("id");
            if(candidates!=null&&!candidates.contains(id))continue;
            JSONObject estimate=estimates.getJSONObject(id), deadline=urgency.optJSONObject(id);
            priors.put(new JSONObject().put("id",id).put("mu_min",estimate.getInt("mu"))
                .put("sigma_min",estimate.getInt("sigma")).put("pred_min",estimate.getInt("pred_duration_min"))
                .put("risk",estimate.getDouble("procrastination_risk"))
                .put("avoid_contention",estimate.getJSONArray("avoid_contention"))
                .put("free_min",deadline==null?JSONObject.NULL:deadline.get("free_min"))
                .put("slack_ratio",deadline==null?JSONObject.NULL:deadline.get("slack_ratio"))
                .put("urgency_level",deadline==null?JSONObject.NULL:deadline.get("level")));
        }
        java.time.ZonedDateTime local=Instant.ofEpochMilli(now).atZone(zone);
        java.time.ZonedDateTime bucket=local.withHour(local.getHour()/2*2).withMinute(0).withSecond(0).withNano(0);
        JSONObject learned=state.getJSONObject("ml_state").getJSONObject("energy_curve");
        double energy=state.getJSONObject("meta").optInt("energy",7);
        JSONArray curve=new JSONArray();
        for(int i=0;i<6;i++,bucket=bucket.plusHours(2)){
            double value=LocalMlEngine.clip(learned.optDouble(Integer.toString(bucket.getHour()/2),energy),1,10);
            curve.put(new JSONObject().put("start",bucket.toOffsetDateTime().toString()).put("energy",Math.round(10*value)/10d));
        }
        payload.put("local_priors",priors).put("energy_curve",curve).put("prediction_at",Instant.ofEpochMilli(now).toString())
            .put("timezone",zone.getId());
    }
    static void prepareImage(JSONObject payload,JSONObject state)throws Exception{
        prepareMemory(payload,state);
        payload.put("school_prefix",state.getJSONObject("campus_graph").optString("school_prefix"));
    }
    private static void prepareMemory(JSONObject payload,JSONObject state)throws Exception{
        JSONObject source=state.getJSONObject("location_aliases"),aliases=new JSONObject();
        java.util.TreeSet<String> keys=new java.util.TreeSet<>();
        source.keys().forEachRemaining(keys::add);
        for(String key:keys){
            Object value=source.opt(key);
            if(value instanceof String)aliases.put(key,value);
        }
        JSONArray sourceSlang=state.getJSONArray("slang_dict"),slang=new JSONArray();
        for(int i=0;i<sourceSlang.length();i++){
            JSONObject entry=sourceSlang.optJSONObject(i);
            if(entry!=null)slang.put(new JSONObject().put("term",entry.optString("term")).put("meaning",entry.optString("meaning")));
        }
        JSONArray nodes=state.getJSONObject("campus_graph").getJSONArray("nodes");
        List<JSONObject> buildings=new java.util.ArrayList<>();
        for(int i=0;i<nodes.length();i++)buildings.add(nodes.getJSONObject(i));
        buildings.sort(Comparator.comparingInt((JSONObject node)->node.optInt("freq")).reversed()
            .thenComparing(node->node.optString("name")));
        JSONArray known=new JSONArray();
        for(JSONObject node:buildings){
            if(known.length()>=30)break;
            String name=node.optString("name").trim();
            if(!name.isEmpty()&&!LocationRules.uncertain(name))known.put(name);
        }
        payload.put("location_aliases",aliases).put("slang_dict",slang).put("known_buildings",known)
            .put("user_preferences",StateV2.preferences(state.optJSONArray("user_preferences")));
    }
    private static String reviewQuery(JSONObject payload){
        String text=payload.optString("text");
        JSONArray history=payload.optJSONArray("history");
        if(history!=null&&text.matches("(?s).*(这[个项]|那[个项]|上一个|刚才).*"))for(int i=history.length()-1;i>=Math.max(0,history.length()-8);i--){
            JSONObject entry=history.optJSONObject(i);
            if(entry!=null&&"user".equals(entry.optString("role"))){
                String prior=entry.optString("content");
                if(SKILLS[2].needsContext(prior))return text+" "+prior;
            }
        }
        return text;
    }
    private static boolean matches(String query,String value){
        if(value.isEmpty()||"null".equals(value))return false;
        if(query.contains(value))return true;
        for(int i=0;i+2<=value.length();i++){
            String chunk=value.substring(i,i+2);
            if(!chunk.matches("复习|目标|准备|任务|日程|概念|整理|学习|测验|绑定")&&query.contains(chunk))return true;
        }
        return false;
    }
    private AiSkillRouter(){}
}
