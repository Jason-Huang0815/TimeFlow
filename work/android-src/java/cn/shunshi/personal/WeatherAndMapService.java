package cn.shunshi.personal;

import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

public final class WeatherAndMapService extends JobService {
    private static final int OLD_FORECAST=301, REFIT=302, FORECAST=303;
    private static final android.os.Handler MAIN=new android.os.Handler(android.os.Looper.getMainLooper());
    private static Flight inFlight;
    private final java.util.Map<JobParameters,Ticket> tickets=new java.util.IdentityHashMap<>();

    private static final class Flight {
        final Context context;
        final long session = Store.session();
        final java.util.List<Ticket> listeners=new java.util.ArrayList<>();
        boolean foreground;
        boolean refreshAgain;
        volatile boolean stopped;
        HttpsURLConnection connection;

        Flight(Context context){this.context=context.getApplicationContext();}
        synchronized void attach(HttpsURLConnection value) throws java.io.IOException {
            if(stopped){value.disconnect();throw new java.io.IOException("stopped");}
            connection=value;
        }
        synchronized void detach(){connection=null;}
        synchronized void stop(){
            stopped=true;
            HttpsURLConnection active=connection;
            if(active!=null)CANCELLER.execute(active::disconnect);
        }
    }
    private static final class Ticket {
        final WeatherAndMapService service;
        final JobParameters job;
        Flight flight;
        volatile boolean stopped;
        Ticket(WeatherAndMapService service,JobParameters job){this.service=service;this.job=job;}
        void completed(){MAIN.post(()->{if(service.tickets.get(job)==this&&!stopped){service.tickets.remove(job);service.jobFinished(job,false);}});}
    }
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor();
    private static final ExecutorService CANCELLER=Executors.newCachedThreadPool();
    private static final long DAY=86400000L;
    private static final java.util.Map<String,Long> poiAttempts=new java.util.LinkedHashMap<String,Long>(32,.75f,true){
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String,Long> item){return size()>128;}
    };

    static void schedule(Context context) {
        JobScheduler jobs=context.getSystemService(JobScheduler.class);
        ComponentName service=new ComponentName(context,WeatherAndMapService.class);
        if(jobs.getPendingJob(OLD_FORECAST)!=null)jobs.cancel(OLD_FORECAST);
        if(jobs.getPendingJob(FORECAST)==null)jobs.schedule(new JobInfo.Builder(FORECAST,service)
            .setPeriodic(15*60000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
        if(jobs.getPendingJob(REFIT)==null)jobs.schedule(new JobInfo.Builder(REFIT,service)
            .setPeriodic(DAY).setRequiresDeviceIdle(true).setRequiresBatteryNotLow(true).setPersisted(true).build());
    }
    static void refreshAsync(Context context) { if(!Store.inDemo(context))enqueue(context,null); }
    static synchronized void refreshMapAfterChange(Context context){
        if(Store.inDemo(context))return;
        if(inFlight!=null&&!inFlight.stopped)inFlight.refreshAgain=true;
        enqueue(context,null);
    }
    private static synchronized void enqueue(Context context,Ticket ticket) {
        if(inFlight==null||inFlight.stopped){
            Flight flight=new Flight(context);
            inFlight=flight;
            WORKER.execute(()->{
                try{refresh(flight);}
                finally {
                    synchronized(WeatherAndMapService.class){
                        if(inFlight==flight)inFlight=null;
                        for(Ticket listener:flight.listeners)listener.completed();
                        flight.listeners.clear();
                        if(flight.refreshAgain&&!flight.stopped&&flight.session==Store.session()&&!Store.inDemo(context))enqueue(context,null);
                    }
                }
            });
        }
        if(ticket==null)inFlight.foreground=true;
        else{ticket.flight=inFlight;inFlight.listeners.add(ticket);}
    }
    @Override public boolean onStartJob(JobParameters job) {
        if(Store.inDemo(this))return false;
        long session=Store.session();
        Ticket ticket=new Ticket(this,job);
        tickets.put(job,ticket);
        if(job.getJobId()==REFIT) WORKER.execute(()->{
            if(!ticket.stopped)Store.updateSession(this,session,state->{if(!ticket.stopped)LocalMlEngine.refit(state,ZoneId.systemDefault());});
            ticket.completed();
        });
        else enqueue(this,ticket);
        return true;
    }
    @Override public boolean onStopJob(JobParameters job) {
        Ticket ticket=tickets.remove(job);
        if(ticket==null)return false;
        ticket.stopped=true;
        Flight flight=ticket.flight;
        if(flight!=null)synchronized(WeatherAndMapService.class){
            flight.listeners.remove(ticket);
            if(!flight.foreground&&flight.listeners.isEmpty())flight.stop();
        }
        return false;
    }
    private static String locationKey(JSONObject graph) {
        return graph.isNull("lat")||graph.isNull("lon")?"":graph.optString("lat")+","+graph.optString("lon");
    }
    private static void refresh(Flight flight) {
        if(flight.stopped||Store.inDemo(flight.context)||flight.session!=Store.session())return;
        Context context=flight.context;
        long now=System.currentTimeMillis();
        try {
            JSONObject snapshot=new JSONObject(Store.load(context));
            JSONObject graph=snapshot.getJSONObject("campus_graph");
            JSONObject cache=snapshot.getJSONObject("weather_cache");
            String location=locationKey(graph);
            android.content.SharedPreferences preferences=Store.prefs(context);
            if(CampusRules.forecastDue(location,cache.optString("location_key"),cache.has("days")?cache.optLong("updated_at"):0,
                preferences.getString("weather_failure_location",""),preferences.getLong("weather_failure_at",0),now)
                &&context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED){
                try {
                    String url=String.format(Locale.ROOT,"https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=weather_code,temperature_2m,wind_speed_10m&wind_speed_unit=kmh&daily=weather_code,wind_speed_10m_max&forecast_days=8&timezone=auto",
                        graph.getDouble("lat"),graph.getDouble("lon"));
                    JSONObject data=get(flight,url);
                    JSONObject forecast=CampusRules.forecast(data.getJSONObject("current"),System.currentTimeMillis()).put("location_key",location);
                    JSONObject days=new JSONObject(), daily=data.optJSONObject("daily");
                    if(daily!=null){
                        JSONArray dates=daily.getJSONArray("time"), codes=daily.getJSONArray("weather_code"), winds=daily.getJSONArray("wind_speed_10m_max");
                        for(int i=0;i<Math.min(8,dates.length());i++){
                            if(codes.isNull(i)||winds.isNull(i))continue;
                            days.put(dates.getString(i),codes.optInt(i)>=51||winds.optDouble(i)>=39);
                        }
                    }
                    forecast.put("days",days);
                    boolean[] written={false};
                    synchronized(flight){
                        if(flight.stopped)return;
                        String error=Store.updateSession(context,flight.session,state->{
                            if(location.equals(locationKey(state.getJSONObject("campus_graph")))){
                                state.put("weather_cache",forecast);
                                written[0]=true;
                            }
                        });
                        written[0]&=error.isEmpty();
                    }
                    if(written[0])TaskSystem.refresh(context,true);
                    else if(!location.equals(locationKey(new JSONObject(Store.load(context)).getJSONObject("campus_graph")))){
                        synchronized(WeatherAndMapService.class){
                            if(!flight.stopped&&inFlight==flight){inFlight=null;enqueue(context,null);}
                        }
                        return;
                    }
                }catch(Exception unavailable){
                    synchronized(flight){
                        if(!flight.stopped)preferences.edit().putString("weather_failure_location",location)
                            .putLong("weather_failure_at",System.currentTimeMillis()).apply();
                    }
                }
            }
            if(flight.stopped||flight.session!=Store.session())return;
            String key=AiCredentials.mapKey(context);
            if(!key.isEmpty()){
                seedLocations(flight,key,now,false);
                seedRoutes(flight,key,now);
            }
        }catch(Exception ignored){/* Default route estimates remain usable offline. */}
    }
    private static String coordinatePair(JSONObject node){
        if(node==null)return "";
        double lat=node.optDouble("lat"),lon=node.optDouble("lon");
        return LocationRules.validCoordinates(lat,lon)?String.format(Locale.ROOT,"%.6f,%.6f",lon,lat):"";
    }
    private static JSONArray searchPoi(Flight flight,JSONObject graph,String source,String keyword,String key)throws Exception{
        String query="&keywords="+keyword+"&offset=20&page=1&key="+key;
        JSONArray combined=new JSONArray();
        String center=coordinatePair(graph);
        java.util.List<String> urls=new java.util.ArrayList<>();
        if(!center.isEmpty())urls.add("https://restapi.amap.com/v3/place/around?location="+center+"&radius=5000&sortrule=distance"+query);
        urls.add("https://restapi.amap.com/v3/place/text?extensions=base"+query);
        boolean succeeded=false;
        for(String url:urls){
            if(flight.stopped)throw new java.io.IOException("cancelled");
            try{
                JSONObject response=get(flight,url);
                JSONArray rows=response.optJSONArray("pois");
                if(!"1".equals(response.optString("status"))||rows==null)continue;
                succeeded=true;
                for(int i=0;i<rows.length();i++)combined.put(rows.get(i));
            }catch(java.io.IOException ignored){}
        }
        if(!succeeded)throw new java.io.IOException("POI search unavailable");
        return LocationRules.rankedPois(new JSONObject().put("pois",combined),graph,source);
    }
    private static void seedLocations(Flight flight,String key,long now,boolean manual)throws Exception{
        Context context=flight.context;
        JSONObject state=new JSONObject(Store.load(context)),graph=state.getJSONObject("campus_graph");
        JSONArray nodes=graph.getJSONArray("nodes");
        int attempts=0;
        java.util.List<JSONObject> ordered=new java.util.ArrayList<>();
        for(int i=0;i<nodes.length();i++)ordered.add(nodes.getJSONObject(i));
        ordered.sort(java.util.Comparator.comparingInt(n->n.has("poi_request")?0:1));
        for(JSONObject node:ordered){
            if((!manual&&attempts>=4)||flight.stopped||flight.session!=Store.session())break;
            String id=node.getString("id"),source=LocationRules.localName(node.getString("name"),graph);
            String generation=node.optString("poi_request");
            if((generation.isEmpty()&&!coordinatePair(node).isEmpty())||LocationRules.hasPoiCard(state,source))continue;
            String marker=flight.session+"|"+id+"|"+generation;
            Long previous=poiAttempts.get(marker);
            if(previous!=null&&now-previous<CampusRules.WEATHER_RETRY)continue;
            poiAttempts.put(marker,now);
            attempts++;
            String query=node.optString("poi_keyword","").trim();
            String keyword=URLEncoder.encode(query.isEmpty()?node.getString("name").replace(" · ",""):query,"UTF-8");
            try{
                JSONArray candidates=searchPoi(flight,graph,query.isEmpty()?source:query,keyword,key);
                synchronized(flight){
                    if(flight.stopped)return;
                    Store.updateSession(context,flight.session,latest->{
                        JSONObject live=latest.getJSONObject("campus_graph");
                        JSONObject current=TaskIntelligence.find(live.getJSONArray("nodes"),"id",id);
                        if(current==null||!generation.equals(current.optString("poi_request"))||generation.isEmpty()&&!coordinatePair(current).isEmpty()||LocationRules.hasPoiCard(latest,source))return;
                        current.remove("poi_request");current.remove("poi_keyword");
                        LocationRules.askPoi(latest,source,candidates);
                    });
                }
            }catch(Exception unavailable){/* Keep the offline estimate for this node. */}
        }
    }
    private static final java.util.Set<String> manualRoutes=new java.util.HashSet<>();
    static synchronized String refreshRoutes(Context context,String from){
        if(Store.inDemo(context))return "演示模式仅显示本地数据";
        final String key;
        try{key=AiCredentials.mapKey(context);}catch(Exception unavailable){return "无法读取高德 Key";}
        if(key.isEmpty())return "请先配置高德 Key";
        if(from==null||from.isEmpty()||from.length()>180)return "起点无效";
        Flight flight=new Flight(context);
        String marker=flight.session+"|"+from;
        if(!manualRoutes.add(marker))return "该起点正在刷新";
        WORKER.execute(()->{
            try{
                if(flight.session!=Store.session())return;
                android.content.SharedPreferences prefs=Store.prefs(context);
                android.content.SharedPreferences.Editor editor=prefs.edit();
                for(String name:prefs.getAll().keySet())if(name.startsWith("route_attempt_"))editor.remove(name);
                editor.apply();
                boolean poiOnly=from.startsWith("poi:");
                String error=Store.updateSession(context,flight.session,state->{
                    if(!poiOnly){LocationRules.resetMissingPlaces(state);return;}
                    JSONObject node=TaskIntelligence.find(state.getJSONObject("campus_graph").getJSONArray("nodes"),"id",from.substring(4));
                    if(node!=null)LocationRules.registerPlace(state,new JSONObject().put("name",node.getString("name")).put("keyword",node.optString("poi_keyword")),true);
                });
                if(!error.isEmpty())return;
                seedLocations(flight,key,System.currentTimeMillis(),true);
                if(poiOnly)return;
                JSONObject graph=new JSONObject(Store.load(context)).getJSONObject("campus_graph");
                JSONArray nodes=graph.getJSONArray("nodes");
                for(int i=0;i<nodes.length()&&flight.session==Store.session();i++){
                    String origin=nodes.getJSONObject(i).getString("id");
                    if(!"*".equals(from)&&!from.equals(origin))continue;
                    for(int j=0;j<nodes.length()&&flight.session==Store.session();j++){
                        String to=nodes.getJSONObject(j).getString("id");
                        if("*".equals(from)?j>i:i!=j)fetchPair(flight,graph,origin,to,key,true);
                    }
                }
            }catch(Exception ignored){}
            finally{synchronized(WeatherAndMapService.class){manualRoutes.remove(marker);}}
        });
        return "";
    }
    private static boolean fetchPair(Flight flight,JSONObject graph,String from,String to,String key,boolean manual)throws Exception{
        JSONArray nodes=graph.getJSONArray("nodes");
        String origin=coordinatePair(TaskIntelligence.find(nodes,"id",from)),dest=coordinatePair(TaskIntelligence.find(nodes,"id",to));
        if(origin.isEmpty()||dest.isEmpty())return false;
        JSONObject row=CampusRules.routeRecord(graph,from,to);
        android.content.SharedPreferences prefs=Store.prefs(flight.context);
        boolean attempted=false;
        for(String mode:new String[]{"walk","ebike"}){
            if(flight.stopped||flight.session!=Store.session())break;
            if(!manual&&row!=null&&row.optString(mode+"_source").matches("amap|amap_reverse|walk_est_reverse"))continue;
            String marker="route_attempt_"+CampusRules.id(from+"|"+to+"|"+origin+"|"+dest+"|"+mode);
            long now=System.currentTimeMillis();
            if(!manual&&now-prefs.getLong(marker,0)<DAY)continue;
            prefs.edit().putLong(marker,now).apply();
            attempted=true;
            boolean found=CampusRules.fetchRouteMode(mode,vehicle->get(flight,"https://restapi.amap.com/v5/direction/"+vehicle+
                "?origin="+origin+"&destination="+dest+"&show_fields=cost&key="+key),(saved,vehicle,minutes,meters)->{
                    synchronized(flight){
                        if(flight.stopped)return;
                        Store.updateSession(flight.context,flight.session,state->{
                            JSONObject live=state.getJSONObject("campus_graph");
                            JSONArray current=live.getJSONArray("nodes");
                            if(origin.equals(coordinatePair(TaskIntelligence.find(current,"id",from)))&&dest.equals(coordinatePair(TaskIntelligence.find(current,"id",to))))
                                CampusRules.saveRoute(live,from,to,saved,vehicle,minutes,meters);
                        });
                    }
                });
            if(!found&&"ebike".equals(mode)&&!flight.stopped)Store.updateSession(flight.context,flight.session,state->{
                JSONObject live=state.getJSONObject("campus_graph");
                JSONArray current=live.getJSONArray("nodes");
                if(origin.equals(coordinatePair(TaskIntelligence.find(current,"id",from)))&&dest.equals(coordinatePair(TaskIntelligence.find(current,"id",to))))
                    CampusRules.estimateRide(live,from,to);
            });
        }
        return attempted;
    }
    private static void seedRoutes(Flight flight,String key,long now)throws Exception{
        JSONObject state=new JSONObject(Store.load(flight.context)),graph=state.getJSONObject("campus_graph");
        java.util.List<JSONObject> booked=TaskIntelligence.tasks(state);
        booked.removeIf(t->t.optBoolean("cancelled")||t.optLong("start")<=0||TaskIntelligence.end(t)<now-180*60000L);
        booked.sort(java.util.Comparator.comparingLong(t->t.optLong("start")));
        int attempted=0;
        for(int i=1;i<booked.size()&&attempted<4&&!flight.stopped;i++){
            JSONObject prior=booked.get(i-1),next=booked.get(i);
            long gap=next.optLong("start")-TaskIntelligence.end(prior);
            String a=prior.optString("campus_node_id"),b=next.optString("campus_node_id");
            if(gap>=0&&gap<=180*60000L&&!a.isEmpty()&&!b.isEmpty()&&!a.equals(b)&&fetchPair(flight,graph,a,b,key,false))attempted++;
        }
    }
    private static JSONObject get(Flight flight,String url)throws Exception {
        HttpsURLConnection connection=(HttpsURLConnection)new URL(url).openConnection();
        flight.attach(connection);
        connection.setConnectTimeout(7000);connection.setReadTimeout(7000);connection.setInstanceFollowRedirects(false);
        try {
            if(connection.getResponseCode()!=200)throw new java.io.IOException();
            try(InputStream input=connection.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];int count;
                while((count=input.read(buffer))>=0){if(bytes.size()+count>262144)throw new java.io.IOException();bytes.write(buffer,0,count);}
                return new JSONObject(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
            }
        } finally {flight.detach();connection.disconnect();}
    }
}
