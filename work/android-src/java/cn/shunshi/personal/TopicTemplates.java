package cn.shunshi.personal;

import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

final class TopicTemplates {
    static final long WINDOW=72*60*LocalMlEngine.MIN;
    private static String key(String title,String role){
        return role+":"+title.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{P}]+","");
    }
    private static JSONObject template(JSONObject state,String tag)throws Exception{
        JSONArray templates=state.getJSONArray("chain_templates");
        JSONObject value=TaskIntelligence.find(templates,"topic_tag",tag);
        if(value==null&&templates.length()<60){
            value=new JSONObject().put("topic_tag",tag).put("items",new JSONArray());
            templates.put(value);
        }
        return value;
    }
    static void observe(JSONObject state,long now)throws Exception{
        JSONArray events=state.getJSONArray("topic_events");
        boolean changed=false;
        for(JSONObject task:TaskIntelligence.tasks(state)){
            if(task.optBoolean("topic_recorded")||task.isNull("topic_tag")||task.isNull("topic_role"))continue;
            String tag=task.optString("topic_tag").trim(), role=task.optString("topic_role");
            if(tag.isEmpty()||tag.length()>64||!role.matches("pre|core|post"))continue;
            task.put("topic_recorded",true);
            if(task.has("template_item"))continue;
            events.put(new JSONObject().put("id",task.getString("id")).put("topic_tag",tag).put("role",role)
                .put("title",task.getString("title")).put("duration",task.getInt("duration"))
                .put("ts",now).put("opt_in",task.optBoolean("topic_pair_opt_in")));
            changed=true;
        }
        while(events.length()>150)events.remove(0);
        if(!changed)return;
        Map<String,List<JSONObject>> groups=new HashMap<>();
        for(int i=0;i<events.length();i++){
            JSONObject e=events.getJSONObject(i);
            groups.computeIfAbsent(e.getString("topic_tag"),x->new ArrayList<>()).add(e);
        }
        for(Map.Entry<String,List<JSONObject>> group:groups.entrySet()){
            List<JSONObject> cores=new ArrayList<>();
            for(JSONObject e:group.getValue())if("core".equals(e.getString("role")))cores.add(e);
            Map<String,Set<String>> matches=new HashMap<>();
            Map<String,JSONObject> info=new HashMap<>();
            Set<String> chosen=new HashSet<>();
            for(JSONObject e:group.getValue()){
                String role=e.getString("role");
                if("core".equals(role))continue;
                JSONObject nearest=null;long distance=WINDOW+1;
                for(JSONObject core:cores){
                    long delta=Math.abs(core.getLong("ts")-e.getLong("ts"));
                    if(delta<=WINDOW&&delta<=distance){nearest=core;distance=delta;}
                }
                if(nearest==null)continue;
                String item=key(e.getString("title"),role);
                matches.computeIfAbsent(item,k->new HashSet<>()).add(nearest.getString("id"));
                info.put(item,e);
                if(e.optBoolean("opt_in")&&nearest.optBoolean("opt_in"))chosen.add(item);
            }
            for(Map.Entry<String,Set<String>> pair:matches.entrySet()){
                String id=pair.getKey();
                if(pair.getValue().size()<2&&!chosen.contains(id))continue;
                JSONObject t=template(state,group.getKey());
                if(t==null||t.optBoolean("disabled"))continue;
                JSONArray items=t.getJSONArray("items");
                JSONObject last=TaskIntelligence.find(items,"id",id), e=info.get(id);
                if(last==null&&items.length()<12)items.put(new JSONObject().put("id",id).put("title",e.getString("title"))
                    .put("role",e.getString("role")).put("duration",e.getInt("duration")).put("declines",0).put("confidence",1));
            }
        }
    }
    static void decline(JSONObject item)throws Exception{
        int count=item.optInt("declines")+1;
        item.put("declines",count);
        if(count>=2)item.put("disabled",true).put("confidence",0);
    }
    static void deleted(JSONObject state,JSONObject task)throws Exception{
        if(task.isNull("topic_tag")||!task.optString("topic_role").matches("pre|post"))return;
        JSONObject t=TaskIntelligence.find(state.getJSONArray("chain_templates"),"topic_tag",task.optString("topic_tag"));
        if(t==null)return;
        JSONObject item=TaskIntelligence.find(t.getJSONArray("items"),"id",
            task.optString("template_item",key(task.optString("title"),task.optString("topic_role"))));
        if(item!=null)decline(item);
    }
    static void apply(JSONObject state,JSONObject core,JSONArray selected,JSONArray shown,boolean unbind)throws Exception{
        if(!"core".equals(core.optString("topic_role")))throw new IllegalArgumentException("这项日程没有可编辑的配套");
        JSONObject t=TaskIntelligence.find(state.getJSONArray("chain_templates"),"topic_tag",core.optString("topic_tag"));
        if(t==null||t.optBoolean("disabled"))throw new IllegalArgumentException("关联已解绑");
        if(unbind){t.put("disabled",true);return;}
        if(!core.isNull("chain_id")||core.optBoolean("done")||core.optBoolean("template_answered"))
            throw new IllegalArgumentException("此日程已处理配套选择或已完成");
        core.put("template_answered",true);
        Set<String> checked=new HashSet<>(), displayed=new HashSet<>();
        for(int i=0;i<selected.length();i++)checked.add(selected.getString(i));
        for(int i=0;i<shown.length();i++)displayed.add(shown.getString(i));
        JSONArray items=t.getJSONArray("items");
        String chain=UUID.randomUUID().toString();
        int pre=0,post=0;
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);String id=item.getString("id");
            if(item.optBoolean("disabled")||!displayed.contains(id))continue;
            if(!checked.contains(id)){decline(item);continue;}
            boolean preparation="pre".equals(item.getString("role"));
            int step=preparation?1:3;
            if(preparation)pre++;else post++;
            state.getJSONArray("tasks").put(new JSONObject().put("id",UUID.randomUUID().toString()).put("title",item.getString("title"))
                .put("kind","flex").put("duration",item.getInt("duration")).put("priority",2).put("done",false)
                .put("chain_id",chain).put("chain_step",step).put("chain_state",preparation?"ready":"locked")
                .put("topic_tag",core.getString("topic_tag")).put("topic_role",item.getString("role")).put("template_item",id));
        }
        if(pre+post==0)return;
        String coreState=core.optLong("start")>0?"scheduled":"ready";
        core.put("chain_id",chain).put("chain_step",2).put("chain_state",coreState);
        JSONArray steps=new JSONArray();
        if(pre>0)steps.put(step(1,"准备事项","ready"));
        steps.put(step(2,core.getString("title"),coreState));
        if(post>0)steps.put(step(3,"后续事项","locked"));
        state.getJSONArray("chains").put(new JSONObject().put("id",chain).put("title",core.getString("topic_tag")).put("steps",steps));
    }
    private static JSONObject step(int index,String title,String state)throws Exception{
        return new JSONObject().put("step",index).put("title",title).put("state",state);
    }
    private TopicTemplates(){}
}
