package cn.shunshi.personal;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

public final class CampusRules {
    static final long WEATHER_INTERVAL=150*60000L, WEATHER_RETRY=10*60000L;
    private static final long VALID_WEATHER=6*60*60000L;
    static JSONObject forecast(JSONObject current,long now)throws Exception {
        int code=current.getInt("weather_code");
        double temp=current.getDouble("temperature_2m"), wind=current.getDouble("wind_speed_10m");
        boolean snow=code>=71&&code<=77||code==85||code==86, rain=code>=51&&!snow;
        String condition=snow?"snow":rain?"rain":wind>=39?"wind":"clear";
        String advice=snow?"路滑，提前步行":rain?"☂ 带伞":wind>=39?"大风，提前步行":"";
        return new JSONObject().put("updated_at",now).put("condition",condition).put("temp_c",temp)
            .put("mode","clear".equals(condition)?"sunny_ebike":"rain_walk").put("advice",advice);
    }
    static boolean forecastDue(String location,String cachedLocation,long updatedAt,String failedLocation,long failedAt,long now) {
        boolean fresh=location.equals(cachedLocation)&&updatedAt>0&&now>=updatedAt&&now-updatedAt<WEATHER_INTERVAL;
        boolean backingOff=location.equals(failedLocation)&&failedAt>0&&now>=failedAt&&now-failedAt<WEATHER_RETRY;
        return !location.isEmpty()&&!fresh&&!backingOff;
    }
    static String mode(JSONObject state,long now) {
        JSONObject weather=state.optJSONObject("weather_cache");
        return weather!=null&&now-weather.optLong("updated_at")<=VALID_WEATHER?"rain_walk".equals(weather.optString("mode"))?"rain_walk":"sunny_ebike":"sunny_ebike";
    }
    static String advice(JSONObject state,long now) {return "rain_walk".equals(mode(state,now))?state.optJSONObject("weather_cache").optString("advice"):"";}
    static boolean badWeather(JSONObject state,long now){return "rain_walk".equals(mode(state,now));}
    static String rawBuilding(JSONObject task,JSONObject graph) {
        if(task.isNull("location"))return "";
        String location=task.optString("location").trim().replaceAll("\\s+"," ");
        if(location.isEmpty())return "";
        return LocationRules.buildingLabel(LocationRules.localName(location,graph));
    }
    static String building(JSONObject task,JSONObject graph,JSONObject state){
        String raw=rawBuilding(task,graph);
        if(task.has("map_excluded_location")&&task.optString("map_excluded_location").equals(raw))return "";
        String name=LocationRules.resolve(raw,state,graph);
        if(!task.optBoolean("done")&&name.equals(raw)&&
            (name.isEmpty()||LocationRules.uncertain(name)||name.matches("(?i)[A-Z]?[0-9]{1,5}(?:室|教室)?"))){
            JSONObject aliases=state.optJSONObject("location_aliases");
            if(aliases!=null){
                String title=LocationRules.key(LocationRules.localName(task.optString("title"),graph)),match="";
                for(java.util.Iterator<String> keys=aliases.keys();keys.hasNext();){
                    String key=keys.next();
                    if(key.length()>match.length()&&(title.equals(key)||key.length()>=3&&title.contains(key)))match=key;
                }
                if(!match.isEmpty())name=aliases.optString(match);
            }
        }
        name=LocationRules.buildingLabel(name);
        return name.isEmpty()||LocationRules.uncertain(name)?"":LocationRules.qualified(name,graph);
    }
    static String id(String name) {return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString();}
    static JSONObject ensureNode(JSONObject graph,String local)throws Exception{
        String name=LocationRules.qualified(local,graph),key=id(name);
        JSONArray nodes=graph.getJSONArray("nodes");
        JSONObject node=TaskIntelligence.find(nodes,"id",key);
        if(node==null){node=newNode(name,key);nodes.put(node);}
        return node;
    }
    private static JSONObject newNode(String name,String key)throws Exception{
        return new JSONObject().put("id",key).put("name",name).put("freq",0)
            .put("lat",JSONObject.NULL).put("lon",JSONObject.NULL);
    }
    static JSONObject routeRecord(JSONObject graph,String from,String to)throws Exception{
        JSONArray routes=graph.optJSONArray("routes");
        for(int i=0;routes!=null&&i<routes.length();i++){
            JSONObject row=routes.getJSONObject(i);
            if(from.equals(row.optString("from"))&&to.equals(row.optString("to")))return row;
        }
        return null;
    }
    static void invalidateRoutes(JSONObject graph,String node)throws Exception{
        JSONArray routes=graph.optJSONArray("routes");
        for(int i=routes==null?-1:routes.length()-1;i>=0;i--){
            JSONObject row=routes.getJSONObject(i);
            if(node.equals(row.optString("from"))||node.equals(row.optString("to")))routes.remove(i);
        }
        JSONArray edges=graph.getJSONArray("edges");
        for(int i=0;i<edges.length();i++){
            JSONObject edge=edges.getJSONObject(i);
            if(!node.equals(edge.optString("from"))&&!node.equals(edge.optString("to")))continue;
            for(String mode:new String[]{"walk","ebike"}){
                if(edge.has(mode+"_estimate")&&edge.optInt("samples")==0)edge.put(mode+"_min",edge.getInt(mode+"_estimate"));
                edge.remove(mode+"_estimate");
            }
            edge.remove("route_seeded");
        }
    }
    interface RouteLookup { JSONObject fetch(String mode)throws Exception; }
    interface RouteSave { void persist(String mode,String vehicle,int minutes,int meters)throws Exception; }
    static boolean fetchRouteMode(String mode,RouteLookup lookup,RouteSave save){
        String[] vehicles="walk".equals(mode)?new String[]{"walking"}:new String[]{"electrobike","bicycling"};
        for(String vehicle:vehicles){
            try{
                JSONObject path=lookup.fetch(vehicle).getJSONObject("route").getJSONArray("paths").getJSONObject(0);
                double seconds=path.getJSONObject("cost").getDouble("duration"),meters=path.getDouble("distance");
                if(!Double.isFinite(seconds)||seconds<=0||seconds>10800||!Double.isFinite(meters)||meters<=0||meters>Integer.MAX_VALUE)continue;
                save.persist(mode,vehicle,(int)Math.ceil(seconds/60),(int)Math.ceil(meters));return true;
            }catch(Exception unavailable){/* Other modes can still succeed. */}
        }
        return false;
    }
    static void saveRoute(JSONObject graph,String from,String to,String mode,String vehicle,int minutes,int meters)throws Exception{
        writeRoute(graph,from,to,mode,vehicle,minutes,meters,"amap");
        JSONObject reverse=routeRecord(graph,to,from);
        if(reverse==null||!"amap".equals(reverse.optString(mode+"_source")))
            writeRoute(graph,to,from,mode,vehicle,minutes,meters,"amap_reverse");
    }
    private static void writeRoute(JSONObject graph,String from,String to,String mode,String vehicle,int minutes,int meters,String source)throws Exception{
        JSONArray routes=graph.optJSONArray("routes");
        if(routes==null){routes=new JSONArray();graph.put("routes",routes);}
        JSONObject row=routeRecord(graph,from,to);
        if(row==null){row=new JSONObject().put("from",from).put("to",to);routes.put(row);}
        row.put(mode+"_min",minutes).put(mode+"_m",meters).put(mode+"_source",source).put(mode+"_vehicle",vehicle);
        JSONObject e=edge(graph.getJSONArray("edges"),from,to);
        if(e!=null&&from.equals(e.optString("from"))&&!e.optBoolean("indoor_transfer")&&e.optInt("samples")==0){
            if(!e.has(mode+"_estimate"))e.put(mode+"_estimate",e.optInt(mode+"_min"));
            e.put(mode+"_min",minutes);
        }
    }
    static void changeSchool(JSONObject graph,String school)throws Exception {
        String old=graph.optString("school_prefix");
        if(old.equals(school))return;
        graph.remove("routes");
        Map<String,String> remap=new HashMap<>();
        JSONArray nodes=graph.getJSONArray("nodes"),edges=graph.getJSONArray("edges");
        for(int i=0;i<nodes.length();i++){
            JSONObject node=nodes.getJSONObject(i);
            String name=node.getString("name");
            if(!old.isEmpty()&&name.startsWith(old))name=name.substring(old.length()).replaceFirst("^[ ·]+","");
            if(!school.isEmpty()&&!name.startsWith(school))name=school+" · "+name;
            String id=id(name);
            remap.put(node.getString("id"),id);
            node.put("id",id).put("name",name);
        }
        for(int i=0;i<edges.length();i++){
            JSONObject edge=edges.getJSONObject(i);
            for(String key:new String[]{"from","to"}){
                String current=edge.optString(key);
                if(remap.containsKey(current))edge.put(key,remap.get(current));
            }
        }
        graph.put("school_prefix",school);
    }
    static void estimateRide(JSONObject row)throws Exception{
        if(row==null||!"amap".equals(row.optString("walk_source"))||hasRideMeasurement(row))return;
        int meters=row.optInt("walk_m"),walk=row.optInt("walk_min");
        row.put("ebike_min",Math.max(2,meters>0?(int)Math.ceil(meters/250.0):Math.round(walk*0.42f)))
            .put("ebike_m",meters).put("ebike_source","walk_est");
    }
    private static boolean hasRideMeasurement(JSONObject row){return row!=null&&row.optString("ebike_source").startsWith("amap");}
    static void estimateRide(JSONObject graph,String from,String to)throws Exception{
        JSONObject row=routeRecord(graph,from,to);
        estimateRide(row);
        if(row==null||!"walk_est".equals(row.optString("ebike_source")))return;
        int minutes=row.getInt("ebike_min"),meters=row.getInt("ebike_m");
        writeRoute(graph,from,to,"ebike","",minutes,meters,"walk_est");
        if(!hasRideMeasurement(routeRecord(graph,to,from)))
            writeRoute(graph,to,from,"ebike","",minutes,meters,"walk_est_reverse");
    }
    static void grow(JSONObject state)throws Exception {
        JSONObject graph=state.getJSONObject("campus_graph");
        JSONArray preferences=state.optJSONArray("user_preferences");
        for(JSONObject task:TaskIntelligence.tasks(state)){
            String room=task.optString("location","").trim();
            if(!LocationRules.roomNumber(room)||task.optBoolean("done"))continue;
            for(int i=preferences==null?-1:preferences.length()-1;i>=0;i--){
                String rule=preferences.optString(i);
                if(!rule.startsWith("课程地点："))continue;
                String[] pair=rule.substring(5).split(" → ",2);
                if(pair.length==2&&!pair[0].isEmpty()&&LocalMlEngine.canonicalTitle(state,task.optString("title")).contains(LocalMlEngine.canonicalTitle(state,pair[0]))){
                    task.put("location",pair[1]+" "+room);break;
                }
            }
        }
        LocationRules.prepare(state,graph);
        JSONArray nodes=graph.getJSONArray("nodes"),edges=graph.getJSONArray("edges");
        Map<String,JSONObject> byId=new HashMap<>();
        for(int i=0;i<nodes.length();i++){JSONObject n=nodes.getJSONObject(i);n.put("freq",n.optInt("archived_freq"));byId.put(n.getString("id"),n);}
        Set<String> referenced=new HashSet<>();
        List<JSONObject> sorted=new ArrayList<>();
        for(JSONObject task:TaskIntelligence.tasks(state)){
            if(task.optBoolean("cancelled"))continue;
            String place=building(task,graph,state);
            if(place.isEmpty()){task.remove("campus_node_id");continue;}
            String key=id(place);referenced.add(key);
            JSONObject node=byId.get(key);
            if(node==null){node=newNode(place,key);nodes.put(node);byId.put(key,node);}
            String type=task.optString("place_type");
            if(type.matches("study|dorm|lab|other")&&(!"other".equals(type)||node.isNull("place_type")))node.put("place_type",type);
            if(task.optBoolean("done")||task.optLong("started_at")>0) node.put("freq",node.optInt("freq")+1);
            task.put("campus_node_id",key);
            if(task.optLong("start")>0)sorted.add(task);
        }
        for(int i=nodes.length()-1;i>=0;i--){
            JSONObject node=nodes.getJSONObject(i);
            String key=node.getString("id");
            if(referenced.contains(key)||node.optBoolean("manual")||node.optInt("archived_freq")>0)continue;
            LocationRules.removePlaceData(state,node);
            byId.remove(key);nodes.remove(i);
        }
        sorted.sort(Comparator.comparingLong(t->t.optLong("start")));
        JSONObject previous=null;
        for(JSONObject task:sorted){
            String to=task.optString("campus_node_id");
            if(previous!=null&&task.optLong("start")-TaskIntelligence.end(previous)<=6*60*60000L
                && TaskIntelligence.end(previous)<=task.optLong("start")) {
                String from=previous.optString("campus_node_id");
                String origin=byId.get(from).getString("name"),destination=byId.get(to).getString("name");
                if(!from.equals(to)&&!LocationRules.similar(origin,destination)&&edge(edges,from,to)==null){
                    if(LocationRules.adjacent(origin,destination)){
                        edges.put(new JSONObject().put("from",from).put("to",to).put("walk_min",4).put("ebike_min",4)
                            .put("peak_factor",1).put("samples",0).put("indoor_transfer",true));
                        previous=task;
                        continue;
                    }
                    int bike=task.optInt("commute_min",0);
                    if(bike<1)bike=5;
                    edges.put(new JSONObject().put("from",from).put("to",to).put("walk_min",Math.max(8,bike*2))
                        .put("ebike_min",bike).put("peak_factor",1.15).put("samples",0));
                }
            }
            previous=task;
        }
        if(nodes.length()<2)return;
        Set<String> connected=new HashSet<>();
        for(int i=0;i<edges.length();i++){
            JSONObject link=edges.getJSONObject(i);
            connected.add(link.getString("from"));connected.add(link.getString("to"));
        }
        List<JSONObject> anchors=new ArrayList<>(byId.values());
        anchors.sort(Comparator.<JSONObject>comparingInt(n->LocationRules.dorm(n.optString("name"))||"dorm".equals(n.optString("place_type"))?0:1)
            .thenComparing(Comparator.comparingInt((JSONObject n)->n.optInt("freq")).reversed()).thenComparing(n->n.optString("id")));
        for(int i=0;i<nodes.length();i++){
            JSONObject node=nodes.getJSONObject(i);
            String key=node.getString("id"),name=node.getString("name");
            boolean allPairs=nodes.length()<=12;
            if(!allPairs&&connected.contains(key))continue;
            for(JSONObject anchor:anchors){
                String other=anchor.getString("id"),otherName=anchor.getString("name");
                if(key.equals(other)||LocationRules.similar(name,otherName))continue;
                if(edge(edges,key,other)!=null)continue;
                boolean indoor=LocationRules.adjacent(name,otherName);
                JSONObject link=new JSONObject().put("from",key).put("to",other).put("walk_min",indoor?4:10)
                    .put("ebike_min",indoor?4:5).put("peak_factor",indoor?1:1.15).put("samples",0).put("route_seeded",false);
                if(indoor)link.put("indoor_transfer",true);
                edges.put(link);
                connected.add(key);connected.add(other);
                if(!allPairs)break;
            }
        }
    }
    static JSONObject edge(JSONArray edges,String a,String b) {
        for(int i=0;i<edges.length();i++){
            JSONObject e=edges.optJSONObject(i);
            if(e!=null&&((a.equals(e.optString("from"))&&b.equals(e.optString("to")))
                ||(b.equals(e.optString("from"))&&a.equals(e.optString("to")))))return e;
        }
        return null;
    }
    static JSONObject route(JSONObject state,JSONObject task,long time,ZoneId zone) throws Exception {
        return routeFrom(state,task,TaskIntelligence.previousCourse(state,time));
    }
    static JSONObject routeFrom(JSONObject state,JSONObject task,JSONObject prev) throws Exception {
        JSONObject graph=state.getJSONObject("campus_graph");
        String to=building(task,graph,state);
        if(prev==null||prev.optBoolean("cancelled")||to.isEmpty())return null;
        String from=building(prev,graph,state);
        if(from.equals(to))return new JSONObject().put("walk_min",0).put("ebike_min",0);
        if(from.isEmpty()||LocationRules.similar(from,to))return null;
        JSONObject route=edge(graph.getJSONArray("edges"),id(from),id(to));
        if(LocationRules.adjacent(from,to)&&(route==null||!route.optBoolean("indoor_transfer"))){
            if(route==null){
                route=new JSONObject().put("from",id(from)).put("to",id(to)).put("samples",0);
                if(TaskIntelligence.find(graph.getJSONArray("nodes"),"id",id(from))!=null&&TaskIntelligence.find(graph.getJSONArray("nodes"),"id",id(to))!=null)
                    graph.getJSONArray("edges").put(route);
            }
            route.put("walk_min",4).put("ebike_min",4).put("peak_factor",1).put("indoor_transfer",true);
        }
        return route;
    }
    // Build one ordered index per refresh. Preserve any longer user-supplied lead.
    static void reminderTravel(JSONObject state,List<TaskRules.Task> tasks,long now,ZoneId zone)throws Exception{
        JSONArray rows=state.getJSONArray("tasks");
        java.util.TreeMap<Long,Integer> arrivals=new java.util.TreeMap<>();
        for(int i=0;i<tasks.size();i++){
            TaskRules.Task t=tasks.get(i);
            if(!t.cancelled&&!t.locked()&&t.start>0&&!t.location.trim().isEmpty())
                arrivals.put(t.end(),i);
        }
        for(int i=0;i<tasks.size();i++){
            TaskRules.Task t=tasks.get(i);
            if(t.done||t.cancelled||t.locked()||t.start<=now)continue;
            Map.Entry<Long,Integer> prior=arrivals.floorEntry(t.start);
            JSONObject target=rows.getJSONObject(i);
            int minutes=0;
            if(prior!=null&&t.start-prior.getKey()<=6*60*60000L)
                minutes=bookingTravel(state,rows.getJSONObject(prior.getValue()),target,prior.getKey(),now,zone);
            else if(QuotaGoals.rain(state,TaskIntelligence.day(t.start,zone),now,zone))
                minutes=commuteFrom(state,target,t.start,zone,true,null);
            t.commuteMinutes=Math.max(t.commuteMinutes,minutes);
        }
    }
    static int bookingTravel(JSONObject state,JSONObject from,JSONObject to,long depart,long now,ZoneId zone)throws Exception{
        if(from.isNull("location")||to.isNull("location")||from.optString("location").trim().isEmpty()||to.optString("location").trim().isEmpty())return 0;
        JSONObject graph=state.getJSONObject("campus_graph");
        String a=building(from,graph,state),b=building(to,graph,state);
        if(a.isEmpty()||b.isEmpty()||a.equals(b))return 0;
        
        boolean walk=QuotaGoals.rain(state,TaskIntelligence.day(depart,zone),now,zone);
        return quote(state,a,b,walk,depart,zone);
    }
    private static int quote(JSONObject state,String a,String b,boolean walk,long depart,ZoneId zone)throws Exception{
        JSONObject graph=state.getJSONObject("campus_graph");
        String mode=walk?"walk_min":"ebike_min",aid=id(a),bid=id(b);
        JSONObject measured=routeRecord(graph,aid,bid),reverse=routeRecord(graph,bid,aid),estimate=edge(graph.getJSONArray("edges"),aid,bid);
        if(LocationRules.adjacent(a,b))return estimate!=null&&estimate.optBoolean("indoor_transfer")?(int)Math.ceil(estimate.optDouble("walk_min",4)):4;
        if(estimate!=null&&estimate.optInt("samples")>0){
            double calibrated=estimate.optDouble(mode,0);
            if(calibrated>0)return (int)Math.ceil(Math.min(180,calibrated*(walk?1.25:1)*(LocalMlEngine.peak(depart,zone)?estimate.optDouble("peak_factor",1):1)));
        }
        double minutes=measured==null?0:measured.optDouble(mode,0);
        if(minutes<=0&&reverse!=null)minutes=reverse.optDouble(mode,0);
        if(minutes<=0&&estimate!=null)minutes=estimate.optDouble(mode,0);
        return (int)Math.ceil(Math.min(180,minutes>0?minutes:walk?10:5));
    }
    static int commute(JSONObject state,JSONObject task,long time,ZoneId zone)throws Exception {
        return commute(state,task,time,zone,badWeather(state,time));
    }
    static int commute(JSONObject state,JSONObject task,long time,ZoneId zone,boolean walk)throws Exception {
        return commuteFrom(state,task,time,zone,walk,TaskIntelligence.previousCourse(state,time));
    }
    static int commuteFrom(JSONObject state,JSONObject task,long time,ZoneId zone,boolean walk,JSONObject previous)throws Exception {
        if("flex".equals(task.optString("kind"))&&(task.isNull("location")||task.optString("location").trim().isEmpty())
            &&building(task,state.getJSONObject("campus_graph"),state).isEmpty())return 0;
        if(previous!=null){
            JSONObject g=state.getJSONObject("campus_graph");
            String a=building(previous,g,state),b=building(task,g,state);
            if(!a.isEmpty()&&!b.isEmpty())return a.equals(b)?0:quote(state,a,b,walk,time,zone);
        }
        JSONObject edge=routeFrom(state,task,previous);
        if(edge!=null&&edge.optBoolean("indoor_transfer"))return (int)Math.ceil(edge.optDouble("walk_min",4));
        if(!task.isNull("needs_travel")&&!task.optBoolean("needs_travel"))return 0;
        int raw=task.optInt("commute_min");
        if(raw==0&&task.optBoolean("needs_travel"))raw=5;
        if(edge==null&&raw==0&&previous!=null&&!task.isNull("location")&&!task.optString("location").isEmpty())raw=5;
        double baseline=edge!=null?edge.optDouble(walk?"walk_min":"ebike_min",0):walk?raw*2:raw;
        double factor=LocalMlEngine.peak(time,zone)?(edge==null?state.getJSONObject("ml_state").optDouble("peak_factor",1.15):edge.optDouble("peak_factor",1.15)):1;
        return (int)Math.ceil(Math.min(180,baseline*(walk?1.25:1)*factor));
    }
    static void calibrate(JSONObject state,JSONObject task,int actual,long now,ZoneId zone)throws Exception {
        if(actual<1||actual>180||task.optInt("actual_commute_min")>0)throw new IllegalArgumentException("请输入 1–180 分钟，单次行程只记一次");
        long at=task.optLong("started_at");
        if(at<=0)at=now;
        boolean walk=task.optLong("started_at")>0?"rain_walk".equals(task.optString("weather_mode")):badWeather(state,now);
        boolean peak=LocalMlEngine.peak(at,zone);
        JSONObject e=route(state,task,at,zone),model=state.getJSONObject("ml_state");
        String metric=walk?"walk_min":"ebike_min";
        double estimated=task.optInt("est_commute_min",commute(state,task,at,zone));
        double corrected=actual/(walk?1.25:1);
        task.put("actual_commute_min",actual).put("is_peak",peak).put("weather_mode",walk?"rain_walk":"sunny_ebike");
        if(e!=null&&e.optBoolean("indoor_transfer")){
            double old=e.optDouble("walk_min",4);
            double updated=LocalMlEngine.ewma(old,LocalMlEngine.clip(actual,old*.5,old*2.5));
            e.put("walk_min",updated).put("ebike_min",updated);
        } else if(peak&&estimated>0) {
            double old=model.optDouble("peak_factor",1.15);
            double observation=LocalMlEngine.clip(corrected/(e==null?estimated/(old*(walk?1.25:1)):e.optDouble(metric,estimated/(walk?1.25:1))),1,2.5);
            model.put("peak_factor",LocalMlEngine.ewma(old,observation));
            if(e!=null&&e.optDouble(metric)>0)e.put("peak_factor",LocalMlEngine.ewma(e.optDouble("peak_factor",1.15),observation));
        } else if(e!=null&&e.optDouble(metric)>0) {
            double old=e.optDouble(metric,corrected);
            e.put(metric,LocalMlEngine.ewma(old,LocalMlEngine.clip(corrected,old*.5,old*2.5)));
        }
        if(e!=null&&e.has("samples"))e.put("samples",e.optInt("samples")+1);
    }
    static void chooseReviewLocation(JSONObject state,JSONObject task,long when)throws Exception {
        JSONArray nodes=state.getJSONObject("campus_graph").getJSONArray("nodes");
        String best="";int bestCost=Integer.MAX_VALUE;boolean known=false;
        for(int i=0;i<nodes.length();i++) {
            JSONObject node=nodes.getJSONObject(i);
            String name=node.optString("name");
            boolean study="study".equals(node.optString("place_type"));
            if(!study&&(known||!name.matches(".*(图书馆|空教室|自习室).*")))continue;
            task.put("location",name);
            JSONObject edge=route(state,task,when,ZoneId.systemDefault());
            int cost=edge==null?30:edge.optInt("walk_min",30);
            if(study&&!known||cost<bestCost){bestCost=cost;best=name;known=study;}
        }
        task.put("location",best);
    }
    private CampusRules(){}
}
