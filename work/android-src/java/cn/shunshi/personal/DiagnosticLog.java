package cn.shunshi.personal;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Local, bounded diagnostic storage. Only sanitized data is written. */
public final class DiagnosticLog {
    static final String PREFS="shunshi_diag";
    private static final String ENTRIES="ai_traces", REDACTED="[REDACTED]";
    private static final int LIMIT=5, RESPONSE_BYTES=1024*1024;
    private static final String CLIP_DIR="diagnostic-clipboard";
    private static final Pattern BEARER=Pattern.compile("(?i)(\\bBearer[ \\t]+)[A-Za-z0-9._~+/%=-]+");
    private static final Pattern SECRET_FIELD=Pattern.compile(
        "(?i)(\\b(?:x-api-key|api[ _-]?key|amap[ _-]?key|map[ _-]?key|access[ _-]?token|authorization)"
        +"[\\\\\"' \\t]*[:=][\\\\\"' \\t]*)(?:Bearer[ \\t]+)?[A-Za-z0-9._~+/%=-]+");
    private static final Pattern SECRET_KEY=Pattern.compile(
        "(?i)x-api-key|api[ _-]?key|amap[ _-]?key|map[ _-]?key|access[ _-]?token|authorization");
    private static final Pattern URL_KEY=Pattern.compile("(?i)([?&](?:key|api_key)=)[A-Za-z0-9._~+/%=-]+");
    private static final Pattern KEY_SHAPE=Pattern.compile("\\bsk-[A-Za-z0-9_-]{12,}");

    static final class Trace {
        final long started=System.currentTimeMillis();
        final String action;
        final String localTime=Instant.ofEpochMilli(started).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString();
        private final ByteArrayOutputStream response=new ByteArrayOutputStream();
        private String endpoint,model,key,request,finish;
        private AiRequestOptions options;
        private int http=-1;
        private boolean complete,overflow,sealed;
        private Throwable cause;

        Trace(String action){this.action=action;}
        synchronized void configure(String base,String model,String key,AiRequestOptions options){
            this.model=model;this.key=key;this.options=options;
            try{endpoint=BailianEndpoint.normalize(base)+"/chat/completions";}catch(IllegalArgumentException ignored){}
        }
        synchronized void sentBody(String raw){if(!sealed)request=raw;}
        synchronized void httpCode(int code){if(!sealed)http=code;}
        synchronized void responseBytes(byte[] bytes,int count){
            if(sealed)return;
            int accepted=Math.min(count,RESPONSE_BYTES-response.size());
            response.write(bytes,0,accepted);
            overflow|=accepted<count;
        }
        synchronized void responseComplete(){if(!sealed)complete=true;}
        synchronized void finishReason(String value){if(!sealed)finish=value;}
        synchronized void cause(Throwable failure){if(!sealed)cause=failure;}
        synchronized JSONObject snapshot(JSONObject result,Throwable error,List<String> secrets)throws Exception{
            sealed=true;
            List<String> known=new ArrayList<>(secrets);
            if(key!=null&&!key.isEmpty())known.add(key);
            StringWriter stack=new StringWriter();
            if(error!=null)error.printStackTrace(new PrintWriter(stack));
            if(cause!=null&&cause!=error&&error!=null&&cause!=error.getCause())cause.printStackTrace(new PrintWriter(stack));
            JSONObject row=new JSONObject().put("timestamp",localTime).put("timestamp_ms",started).put("action",action)
                .put("endpoint",value(endpoint)).put("model",value(model)).put("options",options==null?JSONObject.NULL:options(options))
                .put("request_body",value(request)).put("http_code",http)
                .put("raw_response_body",value(response.size()>0||complete?scrubPartial(response.toString("UTF-8"),known,!complete):null))
                .put("response_complete",complete&&!overflow).put("response_limit_reached",overflow).put("finish_reason",value(finish))
                .put("parsed_result",value(error==null?result:null)).put("error_message",value(error==null?null:error.getMessage()))
                .put("exception_stack",value(error==null?null:stack.toString()));
            return (JSONObject)redact(row,known);
        }
    }

    private static Object value(Object value){return value==null?JSONObject.NULL:value;}
    private static JSONObject options(AiRequestOptions options)throws Exception{
        return new JSONObject().put("jsonMode",options.jsonMode).put("tokenMode",options.tokenMode).put("thinkingMode",options.thinkingMode);
    }
    private static String scrub(String text,List<String> secrets)throws Exception{
        for(String key:secrets){
            if(key==null||key.isEmpty())continue;
            if(key.length()<6){
                text=text.replaceAll("(?<![A-Za-z0-9_])"+Pattern.quote(key)+"(?![A-Za-z0-9_])",REDACTED);
            }else{
                text=text.replace(key,REDACTED).replace(URLEncoder.encode(key,"UTF-8"),REDACTED);
            }
        }
        text=SECRET_FIELD.matcher(text).replaceAll("$1"+REDACTED);
        text=BEARER.matcher(text).replaceAll("$1"+REDACTED);
        text=URL_KEY.matcher(text).replaceAll("$1"+REDACTED);
        return KEY_SHAPE.matcher(text).replaceAll(REDACTED);
    }
    private static String scrubPartial(String text,List<String> secrets,boolean partial)throws Exception{
        if(!partial)return text;
        // A timed-out stream can end midway through an echoed configured credential.
        for(String key:secrets)if(key!=null&&key.length()>1){
            for(String encoded:new String[]{key,URLEncoder.encode(key,"UTF-8")}){
                for(int i=Math.min(encoded.length()-1,text.length());i>=8;i--){
                    if(text.regionMatches(text.length()-i,encoded,0,i)){
                        text=text.substring(0,text.length()-i)+REDACTED;break;
                    }
                }
            }
        }
        return text;
    }
    private static Object redact(Object input,List<String> secrets)throws Exception{
        if(input instanceof JSONObject){
            JSONObject source=(JSONObject)input,result=new JSONObject();
            for(Iterator<String> keys=source.keys();keys.hasNext();){
                String key=keys.next();
                Object value=source.get(key);
                boolean credential=SECRET_KEY.matcher(key).matches()&&(value instanceof String&&!((String)value).isEmpty()||value instanceof Number);
                result.put(scrub(key,secrets),credential?REDACTED:redact(value,secrets));
            }
            return result;
        }
        if(input instanceof JSONArray){
            JSONArray source=(JSONArray)input,result=new JSONArray();
            for(int i=0;i<source.length();i++)result.put(redact(source.get(i),secrets));
            return result;
        }
        if(input instanceof String)return scrub((String)input,secrets);
        if(input instanceof Number&&secrets.contains(input.toString()))return REDACTED;
        return input;
    }

    static void record(Context context,Trace trace,JSONObject result,Throwable error){
        try{save(context.getSharedPreferences(PREFS,Context.MODE_PRIVATE),trace,result,error,AiCredentials.diagnosticSecrets(context));}
        catch(Exception ignored){/* Diagnostics must never change an AI outcome. */}
    }
    static synchronized boolean save(SharedPreferences prefs,Trace trace,JSONObject result,Throwable error,List<String> secrets)throws Exception{
        JSONArray old=read(prefs), next=new JSONArray().put(trace.snapshot(result,error,secrets));
        for(int i=0;i<old.length()&&next.length()<LIMIT;i++)next.put(old.get(i));
        return prefs.edit().putString(ENTRIES,next.toString()).commit();
    }
    private static JSONArray read(SharedPreferences prefs){
        try{return new JSONArray(prefs.getString(ENTRIES,"[]"));}
        catch(Exception malformed){return new JSONArray();}
    }
    static Trace forProfile(Context context,String action){
        Trace trace=new Trace(action);
        try{trace.configure(AiCredentials.base(context),AiCredentials.model(context),null,AiCredentials.options(context));}
        catch(Exception ignored){}
        return trace;
    }
    static String report(Context context,boolean notifications,boolean exact)throws Exception{
        PackageInfo pkg=context.getPackageManager().getPackageInfo(context.getPackageName(),0);
        ZoneId zone=ZoneId.systemDefault();
        JSONObject app=new JSONObject().put("versionName",pkg.versionName)
            .put("versionCode",Build.VERSION.SDK_INT>=28?pkg.getLongVersionCode():pkg.versionCode)
            .put("SDK_INT",Build.VERSION.SDK_INT).put("RELEASE",Build.VERSION.RELEASE).put("device_model",Build.MODEL)
            .put("local_time",Instant.now().atZone(zone).toOffsetDateTime().toString()).put("timezone",zone.getId());
        JSONObject settings=new JSONObject().put("active_slot",AiCredentials.active(context))
            .put("has_amap_key",!AiCredentials.prefs(context).getString("mapKey","").isEmpty())
            .put("notifications_allowed",notifications).put("exact_alarms_allowed",exact)
            .put("location_allowed",context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED)
            .put("demo_mode",Store.inDemo(context));
        JSONArray profiles=new JSONArray();
        for(int slot=0;slot<AiProfiles.LIMIT;slot++){
            String base=AiCredentials.base(context,slot),provider=AiProfiles.PROVIDERS[0];
            for(int i=1;i<AiProfiles.BASES.length;i++)if(AiProfiles.BASES[i].equals(base)){provider=AiProfiles.PROVIDERS[i];break;}
            profiles.put(options(AiCredentials.options(context,slot)).put("slot",slot).put("provider",provider).put("baseUrl",base)
                .put("model",AiCredentials.model(context,slot)).put("has_api_key",AiCredentials.configured(context,slot)));
        }
        settings.put("ai_profiles",profiles);
        return assemble(app,settings,read(context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)),
            new JSONObject(Store.load(context)),AiCredentials.diagnosticSecrets(context)).toString(2);
    }
    static JSONObject assemble(JSONObject app,JSONObject settings,JSONArray traces,JSONObject state,List<String> secrets)throws Exception{
        JSONObject all=new JSONObject().put("app_info",app).put("settings",settings).put("ai_traces",traces).put("full_state",state);
        return (JSONObject)redact(all,secrets);
    }

    static String filename(){
        return "顺时-排障全量数据-"+DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss",java.util.Locale.ROOT)
            .format(Instant.now().atZone(ZoneId.systemDefault()))+".json";
    }
    static void copy(Context context,String report)throws Exception{
        ClipData clip;
        File dir=new File(context.getCacheDir(),CLIP_DIR),current=null;
        if(report.length()<=160000)clip=ClipData.newPlainText("顺时排障全量数据",report);
        else{
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("无法建立诊断剪贴板缓存");
            current=new File(dir,UUID.randomUUID()+".json");
            try(FileOutputStream output=new FileOutputStream(current)){output.write(report.getBytes(StandardCharsets.UTF_8));}
            Uri uri=new Uri.Builder().scheme("content").authority(context.getPackageName()+".diagnostic.clipboard").appendPath(current.getName()).build();
            clip=ClipData.newUri(context.getContentResolver(),"顺时排障全量数据",uri);
        }
        PersistableBundle extras=new PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE",true);
        clip.getDescription().setExtras(extras);
        context.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        File[] older=dir.listFiles();
        if(older!=null)for(File file:older)if(!file.equals(current))file.delete();
    }

    /** Lets apps that support Android's text-stream clipboard paste large reports. */
    public static final class ClipboardProvider extends ContentProvider {
        @Override public boolean onCreate(){return true;}
        @Override public String getType(Uri uri){return "text/plain";}
        @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
            String name=uri.getLastPathSegment();
            if(!"r".equals(mode)||uri.getPathSegments().size()!=1||name==null||!name.matches("[0-9a-f-]{36}\\.json"))
                throw new FileNotFoundException();
            return ParcelFileDescriptor.open(new File(new File(getContext().getCacheDir(),CLIP_DIR),name),ParcelFileDescriptor.MODE_READ_ONLY);
        }
        @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){return null;}
        @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
        @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException();}
        @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException();}
    }
    private DiagnosticLog(){}
}
