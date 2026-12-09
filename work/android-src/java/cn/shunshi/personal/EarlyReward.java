package cn.shunshi.personal;

import static cn.shunshi.personal.LocalMlEngine.MIN;
import java.time.ZoneId;
import java.util.List;
import org.json.JSONObject;

final class EarlyReward {
    static JSONObject offer(JSONObject state, String id, long now, ZoneId zone)throws Exception {
        JSONObject source=TaskIntelligence.find(state.getJSONArray("tasks"),"id",id);
        if(source==null||!source.optBoolean("done")||!source.optBoolean("early_reward")
            ||source.has("reward_choice")||source.optLong("protected_until")<=now)return new JSONObject();
        long start=Math.max(now,source.optLong("protected_from")), end=source.optLong("protected_until");
        List<JSONObject> tasks=TaskIntelligence.tasks(state);
        for(JSONObject task:tasks) {
            if(id.equals(task.optString("id")))continue;
            if(TaskIntelligence.open(task)&&task.optLong("start")>0)
                end=beforeBlock(start,end,task.optLong("start"),TaskIntelligence.end(task));
            long protectedUntil=task.optLong("protected_until");
            if(protectedUntil>start)
                end=beforeBlock(start,end,task.optLong("protected_from",task.optLong("completedAt")),protectedUntil);
        }
        long free=(end-start)/MIN;
        if(free<1)return new JSONObject();
        int energy=state.getJSONObject("meta").getInt("energy");
        JSONObject offer=new JSONObject().put("free_min",free).put("tokens",source.optInt("reward_granted")).put("rest_only",energy<4);
        if(energy<4)return offer;
        end=TaskIntelligence.firstBoundary(start,end,zone);
        if(end<=start)return offer;
        JSONObject deadlines=LocalMlEngine.deadlineUrgencies(state,now,zone);
        JSONObject model=state.getJSONObject("ml_state"),graph=state.getJSONObject("campus_graph"),best=null;
        double high=-Double.MAX_VALUE;
        boolean walk=CampusRules.badWeather(state,now);
        String origin=CampusRules.building(source,graph,state);
        for(JSONObject task:tasks) {
            if(!"flex".equals(task.optString("kind"))||!TaskIntelligence.open(task)||TaskIntelligence.due(task,now)
                ||task.optLong("started_at")>0||task.optBoolean("double_reward"))continue;
            String location=CampusRules.building(task,graph,state);
            int travel=0;
            if(!location.isEmpty()&&!location.equals(origin)){
                if(origin.isEmpty()||CampusRules.routeFrom(state,task,source)==null&&task.optInt("commute_min")<=0)continue;
                travel=CampusRules.commuteFrom(state,task,start,zone,walk,source);
            }
            long begins=start+travel*MIN;
            if(begins<task.optLong("review_earliest")||task.optLong("start")>0&&task.optLong("start")<=begins)continue;
            int core=LocalMlEngine.predict(model,task,energy,begins,zone).getInt("mu");
            long finishes=begins+core*MIN;
            if(TaskIntelligence.errand(task)&&(LocalMlEngine.minute(begins,zone)<450
                ||finishes>TaskIntelligence.at(TaskIntelligence.day(begins,zone),1260,zone)))continue;
            if(finishes>end||finishes>task.optLong("deadline",Long.MAX_VALUE))continue;
            JSONObject assessment=deadlines.optJSONObject(task.getString("id"));
            String level=assessment==null?"normal":assessment.optString("level");
            int urgency="critical".equals(level)?2:"soon".equals(level)?1:0;
            double score=urgency*12-travel+(travel==0?2:0);
            if(score>high){
                high=score;
                best=new JSONObject().put("id",task.getString("id")).put("title",task.getString("title"))
                    .put("travel_min",travel).put("core_min",core).put("start",begins).put("end",finishes);
            }
        }
        if(best!=null)offer.put("task",best);
        return offer;
    }
    private static long beforeBlock(long start,long end,long from,long until) {
        return until>start&&from<end?Math.max(start,from):end;
    }
    static void choose(JSONObject state,String sourceId,String candidate,long now,ZoneId zone)throws Exception {
        JSONObject source=TaskIntelligence.find(state.getJSONArray("tasks"),"id",sourceId);
        if(source==null||!source.optBoolean("early_reward")||source.has("reward_choice"))throw new IllegalArgumentException("这段早鸟时间已经安排好了");
        if(candidate.isEmpty()){source.put("reward_choice","rest");return;}
        JSONObject best=offer(state,sourceId,now,zone).optJSONObject("task");
        if(best==null||!candidate.equals(best.optString("id")))throw new IllegalArgumentException("空档已有变化，剩余时间继续留给休息");
        JSONObject task=TaskIntelligence.find(state.getJSONArray("tasks"),"id",candidate);
        task.put("start",best.getLong("start")).put("end",best.getLong("end")).put("chain_state","scheduled")
            .put("planned_core_min",best.getInt("core_min")).put("planning_buffer_min",0).put("double_reward",true)
            .put("reward_source_id",sourceId);
        source.put("reward_choice","extra").put("protected_from",best.getLong("end"));
    }
    private EarlyReward(){}
}
