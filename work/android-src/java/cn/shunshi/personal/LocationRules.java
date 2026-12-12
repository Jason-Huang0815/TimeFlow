package cn.shunshi.personal;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class LocationRules {
    private static final Pattern WING=Pattern.compile("^(.{2,}(?:楼|公寓|中心))\\s*([A-Za-z])座$");
    private static final String ROOM="[A-Z]?[0-9]{2,5}(?:教室|室)?";
    private static final Pattern ROOM_SUFFIX=Pattern.compile(
        "(?i)(?:[\\s·，,–—-]+("+ROOM+"|[0-9]+楼)|(?<=(?:楼|座|院|馆|中心|公寓|宿舍|区))("+ROOM+"))$");

    static String localName(String name,JSONObject graph) {
        String prefix=graph.optString("school_prefix").trim();
        if(!prefix.isEmpty()&&name.startsWith(prefix))name=name.substring(prefix.length()).replaceFirst("^[ ·]+","");
        return Normalizer.normalize(name.trim(),Normalizer.Form.NFKC).replaceAll("\\s+"," ");
    }
    static String key(String name){return name.replaceAll("[\\s·]+","").toLowerCase(java.util.Locale.ROOT);}
    static boolean generic(String name){return key(name).matches("宿舍|寝室|学生宿舍|学生公寓");}
    static boolean shortBuilding(String name){return key(name).matches("[0-9]{1,3}(栋|幢)");}
    static boolean roomNumber(String name){return name.matches("(?i)[A-Z]?[0-9]{2,4}(?:室|教室)?");}
    static boolean uncertain(String name){return generic(name)||shortBuilding(name)||roomNumber(name);}
    private static boolean hasHan(String text){
        for(int i=0;i<text.length();){
            int cp=text.codePointAt(i);
            if(Character.UnicodeScript.of(cp)==Character.UnicodeScript.HAN)return true;
            i+=Character.charCount(cp);
        }
        return false;
    }
    static String buildingLabel(String name){
        if(!hasHan(name))return name;
        Matcher suffix=ROOM_SUFFIX.matcher(name);
        return suffix.find()?name.substring(0,suffix.start()).trim():name;
    }
    private static String room(String name){
        if(roomNumber(name))return name;
        Matcher suffix=ROOM_SUFFIX.matcher(name);
        return suffix.find()?(suffix.group(1)==null?suffix.group(2):suffix.group(1)):"";
    }
    static boolean needsBuildingCleanup(JSONObject graph)throws Exception{
        JSONArray nodes=graph.getJSONArray("nodes");
        for(int i=0;i<nodes.length();i++){
            String name=localName(nodes.getJSONObject(i).getString("name"),graph);
            if(roomNumber(name)||!name.equals(buildingLabel(name)))return true;
        }
        return false;
    }
    static boolean dorm(String name){return name.matches(".*(公寓|宿舍|寝室|学生楼).*");}
    static String area(String name){
        Matcher m=WING.matcher(name);
        return m.matches()?m.group(1).trim():"";
    }
    static boolean adjacent(String a,String b){
        String area=area(a);
        return !a.equalsIgnoreCase(b)&&!area.isEmpty()&&area.equalsIgnoreCase(area(b));
    }
    static boolean similar(String a,String b){
        String left=key(a),right=key(b);
        return !left.equals(right)&&!uncertain(left)&&!uncertain(right)&&left.matches(".*[0-9]{1,3}(栋|幢)")
            &&left.replace("公寓","").replace("幢","栋").equals(right.replace("公寓","").replace("幢","栋"));
    }
    static String qualified(String local,JSONObject graph){
        String prefix=graph.optString("school_prefix").trim();
        return prefix.isEmpty()?local:prefix+" · "+local;
    }
    static String resolve(String name,JSONObject state,JSONObject graph){
        String local=localName(name,graph);
        JSONObject aliases=state.optJSONObject("location_aliases");
        return aliases==null?local:aliases.optString(key(local),local);
    }
    static JSONObject ask(JSONObject state,String type,String source,String target)throws Exception{
        JSONArray list=state.getJSONArray("pending_confirmations");
        String id=CampusRules.id(type+"|"+key(source)+"|"+(uncertain(source)?"":key(target)));
        JSONObject existing=TaskIntelligence.find(list,"id",id);
        if(existing!=null){
            if(existing.isNull("status"))existing.put("target",target);
            return existing.isNull("status")?existing:null;
        }
        if(list.length()>=60){
            int done=-1;
            for(int i=0;i<list.length();i++)if(!list.getJSONObject(i).isNull("status")){done=i;break;}
            if(done<0)return null;
            list.remove(done);
        }
        JSONObject card=new JSONObject().put("id",id).put("type",type).put("source",source).put("target",target);
        list.put(card);
        return card;
    }
    static boolean validCoordinates(double lat,double lon){
        return Double.isFinite(lat)&&Double.isFinite(lon)&&Math.abs(lat)<=90&&Math.abs(lon)<=180;
    }
    static void registerPlace(JSONObject state,JSONObject params,boolean retry)throws Exception{
        JSONObject graph=state.getJSONObject("campus_graph");
        String name=buildingLabel(localName(resolve(params.getString("name"),state,graph),graph));
        if(name.isEmpty()||uncertain(name))throw new IllegalArgumentException("请补充具体楼栋名称");
        JSONObject existing=TaskIntelligence.find(graph.getJSONArray("nodes"),"id",CampusRules.id(qualified(name,graph)));
        JSONObject node=CampusRules.ensureNode(graph,name);
        if(!retry){
            node.put("manual",true);
            if(existing==null)node.put("poi_request",java.util.UUID.randomUUID().toString());
            return;
        }
        JSONArray cards=state.getJSONArray("pending_confirmations");
        for(int i=cards.length()-1;i>=0;i--){
            JSONObject card=cards.getJSONObject(i);
            if("poi".equals(card.optString("type"))&&key(name).equals(key(card.optString("source"))))cards.remove(i);
        }
        node.put("poi_keyword",params.optString("keyword","").trim());
        node.put("poi_request",java.util.UUID.randomUUID().toString());
    }
    static void resetMissingPlaces(JSONObject state)throws Exception{
        JSONObject graph=state.getJSONObject("campus_graph");
        JSONArray nodes=graph.getJSONArray("nodes");
        for(int i=0;i<nodes.length();i++){
            JSONObject node=nodes.getJSONObject(i);
            if(validCoordinates(node.optDouble("lat"),node.optDouble("lon")))continue;
            registerPlace(state,new JSONObject().put("name",node.getString("name")).put("keyword",node.optString("poi_keyword")),true);
        }
    }
    static void removePlaceData(JSONObject state,JSONObject node)throws Exception{
        JSONObject graph=state.getJSONObject("campus_graph"),aliases=state.getJSONObject("location_aliases");
        String id=node.getString("id"),name=key(localName(node.getString("name"),graph));
        java.util.Set<String> names=new java.util.HashSet<>();names.add(name);
        for(java.util.Iterator<String> it=aliases.keys();it.hasNext();){
            String alias=it.next();if(key(aliases.optString(alias)).equals(name))names.add(alias);
        }
        for(String alias:names)aliases.remove(alias);
        CampusRules.invalidateRoutes(graph,id);
        JSONArray edges=graph.getJSONArray("edges"),cards=state.getJSONArray("pending_confirmations");
        for(int i=edges.length()-1;i>=0;i--){JSONObject e=edges.getJSONObject(i);if(id.equals(e.optString("from"))||id.equals(e.optString("to")))edges.remove(i);}
        for(int i=cards.length()-1;i>=0;i--){
            JSONObject card=cards.getJSONObject(i);
            if(("alias".equals(card.optString("type"))||"poi".equals(card.optString("type")))&&
                (names.contains(key(card.optString("source")))||names.contains(key(card.optString("target")))))cards.remove(i);
        }
    }
    static void deletePlace(JSONObject state,String name)throws Exception{
        JSONObject graph=state.getJSONObject("campus_graph");
        String id=CampusRules.id(qualified(resolve(name,state,graph),graph));
        JSONArray nodes=graph.getJSONArray("nodes");
        for(int i=0;i<nodes.length();i++){
            JSONObject node=nodes.getJSONObject(i);
            if(!id.equals(node.optString("id")))continue;
            for(JSONObject task:TaskIntelligence.tasks(state)){
                if(id.equals(task.optString("campus_node_id"))||node.getString("name").equals(CampusRules.building(task,graph,state))){
                    task.put("map_excluded_location",CampusRules.rawBuilding(task,graph));task.remove("campus_node_id");
                }
            }
            removePlaceData(state,node);nodes.remove(i);return;
        }
        throw new IllegalArgumentException("地点已不存在");
    }
    static boolean hasPoiCard(JSONObject state,String source){
        JSONArray cards=state.optJSONArray("pending_confirmations");
        for(int i=0;cards!=null&&i<cards.length();i++){
            JSONObject card=cards.optJSONObject(i);
            if(card!=null&&"poi".equals(card.optString("type"))&&key(source).equals(key(card.optString("source"))))return true;
        }
        return false;
    }
    static void askPoi(JSONObject state,String source,JSONObject candidate)throws Exception{
        askPoi(state,source,new JSONArray().put(candidate));
    }
    static void askPoi(JSONObject state,String source,JSONArray candidates)throws Exception{
        if(hasPoiCard(state,source))return;
        JSONObject card=ask(state,"poi",source,source);
        if(card==null)return;
        card.put("id",java.util.UUID.randomUUID().toString()).put("candidates",candidates);
        selectCandidate(card,0);
    }
    private static void selectCandidate(JSONObject card,int index)throws Exception{
        JSONObject item=card.getJSONArray("candidates").optJSONObject(index);
        card.put("index",index);
        if(item==null){card.remove("lat");card.remove("lon");card.remove("target");return;}
        card.put("lat",item.getDouble("lat")).put("lon",item.getDouble("lon")).put("target",item.getString("name"));
    }
    static void poiChoice(JSONObject state,JSONObject input)throws Exception{
        JSONObject card=TaskIntelligence.find(state.getJSONArray("pending_confirmations"),"id",input.getString("id"));
        if(card==null||!card.isNull("status")||!"poi".equals(card.optString("type")))throw new IllegalArgumentException("候选已更新");
        if(input.optInt("index",0)!=card.optInt("index",0))throw new IllegalArgumentException("候选已切换");
        JSONArray candidates=card.optJSONArray("candidates");
        switch(input.getString("choice")){
            case "yes":decide(state,card.getString("id"),true,"");break;
            case "next":
                if(candidates==null){
                    candidates=new JSONArray().put(new JSONObject().put("name",card.optString("target")).put("lat",card.optDouble("lat")).put("lon",card.optDouble("lon")));
                    card.put("candidates",candidates);
                }
                selectCandidate(card,Math.min(candidates.length(),card.optInt("index")+1));break;
            case "later":card.put("status","deferred");break;
            case "search":
                String keyword=input.getString("keyword").trim();
                if(keyword.isEmpty()||keyword.length()>180)throw new IllegalArgumentException("请填写搜索词");
                registerPlace(state,new JSONObject().put("name",card.getString("source")).put("keyword",keyword),true);break;
            default:throw new IllegalArgumentException("未知选择");
        }
    }
    static JSONObject selectPoi(JSONObject response,JSONObject graph,String source)throws Exception{
        return rankedPois(response,graph,source).optJSONObject(0);
    }
    static JSONArray rankedPois(JSONObject response,JSONObject graph,String source)throws Exception{
        JSONArray pois=response.optJSONArray("pois");
        String name=key(localName(source,graph));
        java.util.List<JSONObject> ranked=new java.util.ArrayList<>();
        double centerLat=graph.optDouble("lat"),centerLon=graph.optDouble("lon");
        for(int i=0;pois!=null&&i<pois.length();i++){
            JSONObject poi=pois.optJSONObject(i);
            if(poi==null)continue;
            String display=poi.optString("name").trim();
            if(display.length()>180)continue;
            String label=buildingLabel(localName(display,graph));
            if(label.isEmpty()||label.length()>180||uncertain(label)||label.matches(".*(?:入口|出口|停车场|卫生间|便利店|餐厅)$"))continue;
            String[] coordinate=poi.optString("location").split(",",-1);
            if(coordinate.length!=2)continue;
            double lon,lat;
            try{lon=Double.parseDouble(coordinate[0]);lat=Double.parseDouble(coordinate[1]);}
            catch(NumberFormatException invalid){continue;}
            if(!validCoordinates(lat,lon))continue;
            String candidate=key(label);
            int score=candidate.equals(name)?3:similar(candidate,name)||candidate.contains(name)||name.contains(candidate)?2:
                label.matches(".*(?:楼|栋|幢|座|院|馆|中心|公寓|宿舍|区|教学点)$")?1:0;
            if(score==0)continue;
            double distance=validCoordinates(centerLat,centerLon)
                ?Math.hypot(centerLat-lat,(centerLon-lon)*Math.cos(Math.toRadians(centerLat))):0;
            if(distance>0.08)continue;
            String address=poi.opt("address") instanceof String?poi.getString("address"):"";
            ranked.add(new JSONObject().put("name",display).put("poi_id",poi.optString("id")).put("lat",lat).put("lon",lon)
                .put("address",address.substring(0,Math.min(180,address.length()))).put("score",score).put("distance",distance));
        }
        ranked.sort(java.util.Comparator.<JSONObject>comparingInt(row->-row.optInt("score")).thenComparingDouble(row->row.optDouble("distance")));
        JSONArray result=new JSONArray();
        java.util.Set<String> seen=new java.util.HashSet<>();
        for(JSONObject item:ranked){
            String id=item.optString("poi_id");
            if(!seen.add(id.isEmpty()?item.getString("name")+"|"+item.getDouble("lat")+"|"+item.getDouble("lon"):id))continue;
            item.remove("score");item.remove("distance");result.put(item);
            if(result.length()==5)break;
        }
        return result;
    }
    static void prepare(JSONObject state,JSONObject graph)throws Exception{
        JSONArray nodes=graph.getJSONArray("nodes");
        TreeSet<String> names=new TreeSet<>();
        for(JSONObject task:TaskIntelligence.tasks(state))
            if(!task.optBoolean("cancelled")&&!(task.has("map_excluded_location")&&task.optString("map_excluded_location").equals(CampusRules.rawBuilding(task,graph)))){
                String known=CampusRules.building(task,graph,state);
                String name=known.isEmpty()?resolve(CampusRules.rawBuilding(task,graph),state,graph):localName(known,graph);
                if(!name.isEmpty())names.add(buildingLabel(name));
            }
        for(int i=0;i<nodes.length();i++){
            String name=buildingLabel(resolve(nodes.getJSONObject(i).getString("name"),state,graph));
            if(!roomNumber(name))names.add(name);
        }
        Map<String,String> similarNames=new HashMap<>();
        ArrayList<String> dorms=new ArrayList<>();
        for(String name:names){
            if(name.isEmpty()||uncertain(name))continue;
            if(dorm(name))dorms.add(name);
            String base=key(name).replace("公寓","").replace("幢","栋");
            String prior=similarNames.putIfAbsent(base,name);
            if(prior!=null&&similar(prior,name)){
                String canonical=name.contains("公寓")?name:prior;
                ask(state,"alias",canonical.equals(name)?prior:name,canonical);
            }
        }
        for(String name:names)if(uncertain(name)){
            String target="";
            if(shortBuilding(name)){
                ArrayList<String> matching=new ArrayList<>();
                for(String candidate:names)if(!uncertain(candidate)&&key(candidate).endsWith(key(name)))matching.add(candidate);
                if(matching.size()==1)target=matching.get(0);
            }else if(generic(name)&&dorms.size()==1)target=dorms.get(0);
            ask(state,"alias",name,target);
        }
        rebuildGraph(state,graph);
    }
    private static void rebuildGraph(JSONObject state,JSONObject graph)throws Exception{
        JSONArray nodes=graph.getJSONArray("nodes"),edges=graph.getJSONArray("edges");
        Map<String,String> remap=new HashMap<>();
        Map<String,JSONObject> kept=new LinkedHashMap<>();
        for(int i=0;i<nodes.length();i++){
            JSONObject node=nodes.getJSONObject(i);
            String local=buildingLabel(resolve(node.getString("name"),state,graph));
            if(uncertain(local))continue;
            String name=qualified(local,graph), id=CampusRules.id(name);
            remap.put(node.getString("id"),id);
            JSONObject previous=kept.get(id);
            if(previous==null)kept.put(id,node.put("id",id).put("name",name));
            else{
                if(node.optBoolean("manual"))previous.put("manual",true);
                previous.put("archived_freq",previous.optInt("archived_freq")+node.optInt("archived_freq"));
                if(node.optBoolean("poi_confirmed")&&!previous.optBoolean("poi_confirmed")){
                    previous.put("lat",node.get("lat")).put("lon",node.get("lon")).put("poi_confirmed",true);
                }
                for(String field:new String[]{"lat","lon","place_type"})if(previous.isNull(field))previous.put(field,node.opt(field));
            }
        }
        Map<String,JSONObject> links=new LinkedHashMap<>();
        for(int i=0;i<edges.length();i++){
            JSONObject edge=edges.getJSONObject(i);
            String from=remap.get(edge.optString("from")),to=remap.get(edge.optString("to"));
            if(from==null||to==null||from.equals(to)||similar(kept.get(from).getString("name"),kept.get(to).getString("name")))continue;
            if(adjacent(kept.get(from).getString("name"),kept.get(to).getString("name"))&&!edge.optBoolean("indoor_transfer")){
                edge.put("walk_min",4).put("ebike_min",4).put("peak_factor",1).put("samples",0).put("indoor_transfer",true);
            }
            String key=from.compareTo(to)<0?from+to:to+from;
            JSONObject other=links.get(key);
            if(other==null||edge.optInt("samples")>other.optInt("samples")||
                edge.optInt("samples")==other.optInt("samples")&&edge.optBoolean("route_seeded")&&!other.optBoolean("route_seeded"))
                links.put(key,edge.put("from",from).put("to",to));
        }
        remapRoutes(graph,remap);
        graph.put("nodes",new JSONArray(kept.values())).put("edges",new JSONArray(links.values()));
    }
    // Alias edits change the name-derived key, not the physical trip.
    // Coordinate changes still invalidate both directions in decide().
    private static void remapRoutes(JSONObject graph,Map<String,String> ids)throws Exception{
        JSONArray routes=graph.optJSONArray("routes");
        if(routes==null)return;
        Map<String,JSONObject> unique=new LinkedHashMap<>();
        for(int i=0;i<routes.length();i++){
            JSONObject row=routes.getJSONObject(i);
            String a=ids.get(row.optString("from")),b=ids.get(row.optString("to"));
            if(a==null||b==null||a.equals(b))continue;
            String pair=a+":"+b;
            JSONObject prior=unique.get(pair);
            if(prior==null){
                unique.put(pair,row.put("from",a).put("to",b));
                continue;
            }
            for(String mode:new String[]{"walk","ebike"}){
                if(row.optInt(mode+"_min")<=0)continue;
                if(prior.optInt(mode+"_min")>0&&("amap".equals(prior.optString(mode+"_source"))||
                    !"amap".equals(row.optString(mode+"_source"))))continue;
                for(String field:new String[]{"_min","_m","_vehicle","_source"})
                    prior.put(mode+field,row.opt(mode+field));
            }
        }
        graph.put("routes",new JSONArray(unique.values()));
    }
    static void decide(JSONObject state,String id,boolean accept,String proposed)throws Exception{
        JSONObject card=TaskIntelligence.find(state.getJSONArray("pending_confirmations"),"id",id);
        if(card==null||!card.isNull("status"))return;
        if(accept&&"alias".equals(card.optString("type"))){
            bind(state,card.getString("source"),proposed.trim().isEmpty()?card.optString("target"):proposed);
        }
        if(accept&&"poi".equals(card.optString("type"))){
            JSONObject graph=state.getJSONObject("campus_graph");
            double lat=card.optDouble("lat"),lon=card.optDouble("lon");
            if(!validCoordinates(lat,lon))throw new IllegalArgumentException("地图坐标无效");
            String source=localName(card.getString("source"),graph);
            String target=buildingLabel(resolve(card.getString("target"),state,graph));
            if(target.isEmpty()||uncertain(target))throw new IllegalArgumentException("地图楼栋无效");
            if(key(source).equals(key(target)))target=source;
            else {CampusRules.invalidateRoutes(graph,CampusRules.id(qualified(source,graph)));bind(state,source,target);}
            JSONObject node=CampusRules.ensureNode(graph,target);
            CampusRules.invalidateRoutes(graph,node.getString("id"));
            node.put("lat",lat).put("lon",lon).put("poi_confirmed",true);
            JSONArray candidates=card.optJSONArray("candidates");
            JSONObject chosen=candidates==null?null:candidates.optJSONObject(card.optInt("index"));
            if(chosen!=null)node.put("poi_id",chosen.optString("poi_id")).put("poi_address",chosen.optString("address"));
            CampusRules.grow(state);
        }
        card.put("status",accept?"confirmed":"ignored");
    }
    static void bind(JSONObject state,String alias,String canonical)throws Exception{
            JSONObject graph=state.getJSONObject("campus_graph"), aliases=state.getJSONObject("location_aliases");
            String source=localName(alias,graph);
            String target=buildingLabel(resolve(canonical,state,graph));
            if(roomNumber(source))throw new IllegalArgumentException("教室号需搭配课程或楼栋，不能作为全校地点别名");
            if(source.isEmpty()||source.length()>180)throw new IllegalArgumentException("地点别名无效");
            if(target.isEmpty()||target.length()>180||uncertain(target)||key(source).equals(key(target)))
                throw new IllegalArgumentException("请输入具体楼栋全名");
            if(aliases.length()>=180&&!aliases.has(key(source)))throw new IllegalArgumentException("地点别名已达上限");
            aliases.put(key(source),target);
            for(java.util.Iterator<String> names=aliases.keys();names.hasNext();){
                String name=names.next();
                if(key(aliases.getString(name)).equals(key(source)))aliases.put(name,target);
            }
            for(JSONObject task:TaskIntelligence.tasks(state)){
                if(task.optBoolean("done")||task.optBoolean("cancelled")||task.isNull("location"))continue;
                String location=localName(task.optString("location"),graph);
                if(!key(source).equals(key(location))&&!key(source).equals(key(CampusRules.rawBuilding(task,graph))))continue;
                String room=room(location);
                String updated=room.isEmpty()?target:target+" "+room;
                if(updated.length()>200)throw new IllegalArgumentException("规范后的地点过长");
                task.put("location",updated);
            }
            Matcher number=Pattern.compile("([0-9]{1,3}(?:栋|幢))$").matcher(target);
            if(aliases.length()<180&&number.find()&&dorm(target)){
                String shortName=number.group();
                boolean unique=true;
                for(JSONObject task:TaskIntelligence.tasks(state)){
                    String other=resolve(CampusRules.rawBuilding(task,graph),state,graph);
                    if(!uncertain(other)&&!other.equals(target)&&other.endsWith(shortName)&&!similar(other,target)){unique=false;break;}
                }
                if(unique&&!aliases.has(key(shortName)))aliases.put(key(shortName),target);
            }
            JSONArray list=state.getJSONArray("pending_confirmations");
            for(int i=0;i<list.length();i++){
                JSONObject other=list.getJSONObject(i);
                String name=key(other.optString("source"));
                if(!other.isNull("status")||!aliases.has(name))continue;
                if("alias".equals(other.optString("type")))other.put("status","confirmed");
                if("poi".equals(other.optString("type"))&&!key(aliases.getString(name)).equals(key(other.optString("target"))))
                    other.put("status","ignored");
            }
            CampusRules.ensureNode(graph,target);
            CampusRules.grow(state);
    }
    private LocationRules(){}
}
