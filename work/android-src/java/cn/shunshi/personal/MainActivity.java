package cn.shunshi.personal;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int PICK_LAB_IMAGE = 46, IMAGE_LIMIT = 1280;
    private final ExecutorService imageWorker = Executors.newSingleThreadExecutor();
    private String imagePickerToken, selectedImageToken, selectedImage;
    private boolean preparingImage;
    private ImageNotice imageNotice;
    private static final class ImageNotice {
        final String token, status, message;
        ImageNotice(String token,String status,String message){
            this.token=token;this.status=status;this.message=message;
        }
    }
    private WebView web;
    private String exportContent;
    private volatile String diagnosticSnapshot;
    private boolean loaded=false;
    private boolean pageFailed=false;
    private WidgetPinController widgetPin;
    private AiController ai;
    private final BroadcastReceiver changes=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){sync();if(widgetPin!=null)widgetPin.check(false);}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null){
            imagePickerToken=state.getString("image_picker_token");
            String interrupted=state.getString("image_interrupted_token");
            if(interrupted!=null)imageNotice=new ImageNotice(interrupted,"error","顺时已重启，请重新选择图片");
        }
        widgetPin=new WidgetPinController(this,this::widgetFeedback,this::sync);
        ai=new AiController(this,this::aiResult,this::sync);
        web=new WebView(this);setContentView(web);web.setBackgroundColor(0xfffffdf8);
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setBlockNetworkLoads(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);settings.setSupportMultipleWindows(false);
        web.addJavascriptInterface(new Bridge(),"ShunshiAndroid");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return !LocalPage.isTrusted(request.getUrl().toString());}
            @Override public boolean shouldOverrideUrlLoading(WebView view,String url){return !LocalPage.isTrusted(url);}
            @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){
                String url = request.getUrl().toString();
                LocalPage.Response response=LocalPage.respond(request.isForMainFrame() && !LocalPage.isTrusted(url) ? "" : url,
                    request.getMethod(),name->getAssets().open(name));
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                headers.put("X-Content-Type-Options", "nosniff");
                boolean svg = "image/svg+xml".equals(response.mime);
                if (svg) headers.put("Content-Security-Policy", "sandbox; default-src 'none'; style-src 'unsafe-inline'");
                String encoding = svg || response.mime.startsWith("text/") ? "UTF-8" : null;
                return new WebResourceResponse(response.mime,encoding,response.code,response.reason,headers,response.body);
            }
            @Override public void onPageStarted(WebView view,String url,android.graphics.Bitmap icon){loaded=false;pageFailed=false;}
            @Override public void onPageFinished(WebView view,String url){loaded=!pageFailed&&LocalPage.isTrusted(url);if(loaded){sync();deliverImageNotice();openCheckout();}}
            @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){if(request.isForMainFrame())loadError("错误代码 "+error.getErrorCode());}
            @Override public void onReceivedHttpError(WebView view,WebResourceRequest request,WebResourceResponse response){if(request.isForMainFrame())loadError("页面状态 "+response.getStatusCode());}
        });
        IntentFilter filter=new IntentFilter(Store.CHANGED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(changes,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(changes,filter);
        web.loadUrl(LocalPage.URL);
        TaskSystem.refresh(this,false);
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);openCheckout();}
    private void openCheckout(){
        if(loaded&&web!=null&&"cn.shunshi.personal.CHECKOUT".equals(getIntent().getAction())){
            getIntent().setAction(null);
            web.evaluateJavascript("window.openWidgetCheckout && window.openWidgetCheckout()",null);
        }
    }
    private void sync(){if(loaded&&web!=null)web.evaluateJavascript("window.nativeStateChanged && window.nativeStateChanged()",null);}
    private void widgetFeedback(String message){if(loaded&&web!=null)web.evaluateJavascript("window.nativeWidgetFeedback && window.nativeWidgetFeedback("+JSONObject.quote(message)+")",null);}
    private void aiResult(JSONObject result){if(loaded&&web!=null)web.evaluateJavascript("window.nativeAiResult && window.nativeAiResult("+result.toString()+")",null);}
    private void loadError(String detail){
        if(pageFailed||isFinishing())return;pageFailed=true;loaded=false;
        new AlertDialog.Builder(this).setTitle("顺时的本地界面未能加载")
            .setMessage("请点重试。若仍然失败，请将此提示告诉开发者。\n"+detail)
            .setPositiveButton("重试",(dialog,which)->web.loadUrl(LocalPage.URL)).setNegativeButton("关闭",(dialog,which)->finish()).show();
    }
    @Override protected void onResume(){super.onResume();if(web!=null){web.onResume();sync();TaskSystem.refresh(this,true);if(widgetPin!=null)widgetPin.check(true);}
        WeatherAndMapService.schedule(this);WeatherAndMapService.refreshAsync(this);CapsuleFeedJob.schedule(this);
    }
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus&&widgetPin!=null)widgetPin.check(false);}
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        if(!preparingImage)state.putString("image_picker_token",imagePickerToken);
        state.putString("image_interrupted_token",preparingImage?imagePickerToken:selectedImageToken);
    }
    @Override protected void onPause(){if(web!=null)web.onPause();super.onPause();}
    @Override protected void onDestroy(){unregisterReceiver(changes);imageWorker.shutdownNow();if(widgetPin!=null)widgetPin.close();if(ai!=null)ai.close();if(web!=null){web.removeJavascriptInterface("ShunshiAndroid");web.destroy();web=null;}
        if(campusListener!=null){getSystemService(android.location.LocationManager.class).removeUpdates(campusListener);campusListener=null;}
        super.onDestroy();
    }
    @Override public void onBackPressed(){web.evaluateJavascript("window.nativeBack ? window.nativeBack() : false",result->{if(!"true".equals(result))finish();});}
    private void message(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    private void openSettings(Intent intent){try{startActivity(intent);}catch(Exception e){message("请到系统设置的应用管理中找到「顺时」，调整相关权限。");}}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);sync();TaskSystem.refresh(this,true);
        if(request==47&&results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED&&locationPermissionSession==Store.session()) locateCampus();
    }
    private android.location.LocationListener campusListener;
    private long locationPermissionSession;
    private void locateCampus(){
        if(Store.inDemo(this)){message("演示沙盒使用仿真校区和天气");return;}
        long session=Store.session();
        if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            locationPermissionSession=session;
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},47);return;
        }
        android.location.LocationManager locations=getSystemService(android.location.LocationManager.class);
        if(campusListener!=null)return;
        try{
            android.location.Location cached=locations.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER);
            if(cached!=null&&System.currentTimeMillis()-cached.getTime()<3600000L){cacheCampus(cached,session);return;}
            campusListener=new android.location.LocationListener(){
                @Override public void onLocationChanged(android.location.Location location){
                    locations.removeUpdates(this);campusListener=null;if(!isDestroyed()&&session==Store.session())cacheCampus(location,session);
                }
                @Override public void onProviderEnabled(String name){}
                @Override public void onProviderDisabled(String name){}
                @Override public void onStatusChanged(String name,int status,Bundle extras){}
            };
            android.location.LocationListener active=campusListener;
            locations.requestSingleUpdate(android.location.LocationManager.NETWORK_PROVIDER,active,getMainLooper());
            new android.os.Handler(getMainLooper()).postDelayed(()->{
                if(campusListener!=active)return;
                locations.removeUpdates(active);campusListener=null;
                if(!isDestroyed())message("暂时取不到粗略定位，请开启系统定位后重试");
            },12000);
        }catch(Exception unavailable){campusListener=null;message("粗略定位不可用，请检查系统定位设置");}
    }
    private void cacheCampus(android.location.Location location,long session){
        double lat=Math.round(location.getLatitude()*100)/100d, lon=Math.round(location.getLongitude()*100)/100d;
        String error=Store.updateSession(this,session,state->{
            JSONObject graph=state.getJSONObject("campus_graph");
            if(graph.optDouble("lat")!=lat||graph.optDouble("lon")!=lon)
                state.getJSONObject("weather_cache").put("updated_at",0);
            graph.put("lat",lat).put("lon",lon);
        });
        if(!error.isEmpty()){message(error);return;}
        message("已缓存粗略校区位置");WeatherAndMapService.refreshAsync(this);
    }
    private void configureCampus(){
        android.widget.LinearLayout form=new android.widget.LinearLayout(this);form.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.EditText prefix=new android.widget.EditText(this),key=new android.widget.EditText(this);
        prefix.setHint("学校名称（可选）");key.setHint("高德 Web 服务 Key（可选）");
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);key.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        try{prefix.setText(new JSONObject(Store.load(this)).getJSONObject("campus_graph").optString("school_prefix"));}catch(Exception ignored){}
        form.addView(prefix);form.addView(key);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("校园与路线").setMessage("校名用于规范楼栋；选填高德 Key 后，楼栋名和路线坐标会发送给高德。留空沿用已有 Key。")
            .setView(form).setNegativeButton("取消",null).setNeutralButton("清除高德 Key",(d,w)->{
                try{AiCredentials.saveMapKey(this,"");message("已清除高德 Key");}catch(Exception e){message("清除失败");}
            }).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                String school=prefix.getText().toString().trim(), secret=key.getText().toString().trim();
                if(school.length()>80)throw new IllegalArgumentException("学校名称最长 80 字");
                if(!secret.isEmpty())AiCredentials.saveMapKey(this,secret);
                String error=Store.update(this,state->CampusRules.changeSchool(state.getJSONObject("campus_graph"),school));
                if(!error.isEmpty())throw new IllegalArgumentException(error);
                key.setText("");dialog.dismiss();WeatherAndMapService.refreshAsync(this);
            }catch(Exception e){message(e instanceof IllegalArgumentException?e.getMessage():"校园设置保存失败");}
        }));
        dialog.show();
    }
    private String buildDiagnosticReport()throws Exception{
        return DiagnosticLog.report(this,TaskSystem.notificationsAllowed(this),TaskSystem.exactAllowed(this));
    }

    private void startExport(String name,String mime,String content){
        if(exportContent!=null){message("请先完成当前文件保存操作");return;}
        exportContent=content;
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE,name);
        try{startActivityForResult(intent,45);}
        catch(Exception e){exportContent=null;message("未找到文件保存工具");}
    }

    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==45){String content=exportContent;exportContent=null;
            if(result==RESULT_OK&&data!=null&&data.getData()!=null&&content!=null){
                try(OutputStream output=getContentResolver().openOutputStream(data.getData())){if(output==null)throw new Exception();output.write(content.getBytes(StandardCharsets.UTF_8));message("文件已保存");}
                catch(Exception e){message("保存失败，请重试");}
            }
        }
        if(request!=PICK_LAB_IMAGE||imagePickerToken==null)return;
        String token=imagePickerToken;
        if(result==RESULT_CANCELED){finishImage(token,null,"cancelled","已取消选图，可再次选择");return;}
        Uri uri=data==null?null:data.getData();
        if(uri==null&&data!=null&&data.getClipData()!=null&&data.getClipData().getItemCount()>0)
            uri=data.getClipData().getItemAt(0).getUri();
        if(result!=RESULT_OK||uri==null||!"content".equals(uri.getScheme())){
            imageFailure(token,"系统未返回可读取的图片，请重新选择",null);
            return;
        }
        Uri source=uri;
        preparingImage=true;
        imageWorker.execute(()->{
            try{
                String image=compressImage(source);
                runOnUiThread(()->finishImage(token,image,"ready",""));
            }catch(OutOfMemoryError oversized){
                runOnUiThread(()->imageFailure(token,"图片太大，建议先截屏或裁剪后重试",oversized));
            }catch(Exception invalid){
                String message=invalid instanceof SecurityException?"系统未授予此图片的读取权限，请换一张或先保存到本机":
                    invalid instanceof ImageTooLarge?"图片压缩后仍然过大，建议裁剪或截图后重试":"无法读取这张图片，请先保存到本机或换一张后重试";
                runOnUiThread(()->imageFailure(token,message,invalid));
            }
        });
    }
    private static final class ImageTooLarge extends IOException {}
    private void imageFailure(String token,String message,Throwable error){
        DiagnosticLog.record(this,new DiagnosticLog.Trace("universal_image"),null,new IOException(message,error));
        finishImage(token,null,"error",message);
    }
    private void finishImage(String token,String image,String status,String message){
        if(!token.equals(imagePickerToken)||isDestroyed())return;
        imagePickerToken=null;preparingImage=false;
        selectedImage=image;selectedImageToken=image==null?null:token;
        imageNotice=new ImageNotice(token,status,message);
        deliverImageNotice();
    }
    private void deliverImageNotice(){
        ImageNotice notice=imageNotice;
        if(notice==null||!loaded||web==null)return;
        web.evaluateJavascript("window.nativeImagePicked && window.nativeImagePicked("+JSONObject.quote(notice.token)
            +","+JSONObject.quote(notice.status)+","+JSONObject.quote(notice.message)+")",ack->{
                if(imageNotice==notice&&"true".equals(ack))imageNotice=null;
            });
    }
    private void openImagePicker(String token){
        if(token==null||!token.matches("[A-Za-z0-9_-]{1,100}")||isDestroyed())return;
        if(imagePickerToken!=null){
            web.evaluateJavascript("window.nativeImagePicked && window.nativeImagePicked("+JSONObject.quote(token)
                +",'error','正在读取上次选中的图片，请稍后再试')",null);
            return;
        }
        selectedImage=null;selectedImageToken=null;imageNotice=null;
        imagePickerToken=token;
        Intent[] choices=Build.VERSION.SDK_INT>=33?new Intent[]{
            new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"),
            new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
            new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")}:
            new Intent[]{new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
                new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")};
        Exception last=null;
        for(Intent intent:choices){
            try{startActivityForResult(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),PICK_LAB_IMAGE);return;}
            catch(RuntimeException unavailable){last=unavailable;}
        }
        imageFailure(token,"未能打开系统图片选择器，请检查系统相册或文件应用",last);
    }
    private String compressImage(Uri uri) throws IOException {
        Bitmap image;
        if (Build.VERSION.SDK_INT >= 28) {
            image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), uri), (decoder, info, source) -> {
                int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                float scale = Math.min(1f, (float) IMAGE_LIMIT / Math.max(width, height));
                decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        } else {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try (InputStream input = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(input, null, options); }
            int longest = Math.max(options.outWidth, options.outHeight);
            if (longest <= 0) throw new IOException("Invalid image");
            options.inSampleSize = 1;
            while (longest / options.inSampleSize >= 2 * IMAGE_LIMIT) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            try (InputStream input = getContentResolver().openInputStream(uri)) { image = BitmapFactory.decodeStream(input, null, options); }
        }
        if (image == null) throw new IOException("Invalid image");
        try {
            int width = image.getWidth(), height = image.getHeight();
            float scale = (float) IMAGE_LIMIT / Math.max(width, height);
            if (scale < 1f) {
                Bitmap scaled = Bitmap.createScaledBitmap(image, Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)), true);
                if (scaled != image) image.recycle();
                image = scaled;
            }
            ByteArrayOutputStream output=new ByteArrayOutputStream();
            for(int quality:new int[]{80,65,50}){
                output.reset();
                if(!image.compress(Bitmap.CompressFormat.JPEG,quality,output))throw new IOException("JPEG compression failed");
                if(output.size()<=BailianHttp.MAX_IMAGE_BYTES)
                    return BailianHttp.IMAGE_PREFIX+android.util.Base64.encodeToString(output.toByteArray(),android.util.Base64.NO_WRAP);
            }
            throw new ImageTooLarge();
        } finally {
            image.recycle();
        }
    }
    public class Bridge {
        @JavascriptInterface public String blockedSuggestion(String id){
            try{
                JSONObject state=new JSONObject(Store.load(MainActivity.this));
                JSONObject source=TaskIntelligence.find(state.getJSONArray("tasks"),"id",id);
                JSONObject next=ResourceContention.shortTask(state,source,System.currentTimeMillis());
                if(next!=null)return new JSONObject().put("id",next.getString("id")).put("title",next.getString("title"))
                    .put("duration",next.getInt("duration")).toString();
            }catch(Exception ignored){}
            return "{}";
        }
        @JavascriptInterface public String refreshCampusRoutes(String from){return WeatherAndMapService.refreshRoutes(MainActivity.this,from);}
        @JavascriptInterface public void locateWeather(){runOnUiThread(()->locateCampus());}
        @JavascriptInterface public void configureCampus(){runOnUiThread(()->MainActivity.this.configureCampus());}
        @JavascriptInterface public String executeActions(String raw){
            try{
                if(raw==null||raw.length()>5000)return "{\"error\":\"请求无效\"}";
                JSONObject result=Store.executeActions(MainActivity.this,new JSONObject(raw));
                if(result.optString("error").isEmpty())runOnUiThread(()->{
                    TaskSystem.refresh(MainActivity.this,true);
                    CapsuleFeedJob.schedule(MainActivity.this);
                    WeatherAndMapService.refreshMapAfterChange(MainActivity.this);
                });
                return result.toString();
            }catch(Exception invalid){return "{\"error\":\"执行请求无效\"}";}
        }
        @JavascriptInterface public String intelligence(String raw){
            try{
                if(raw==null||raw.length()>20000)return "请求无效";
                JSONObject input=new JSONObject(raw);
                String error=Store.intelligence(MainActivity.this,input);
                if(error.isEmpty())runOnUiThread(()->{
                    TaskSystem.refresh(MainActivity.this,true);
                    if("capsule_window".equals(input.optString("action")))CapsuleFeedJob.schedule(MainActivity.this);
                    if("confirmation_decide".equals(input.optString("action"))&&input.optBoolean("accepted")||"poi_search".equals(input.optString("action"))||"poi_choice".equals(input.optString("action"))&&("yes".equals(input.optString("choice"))||"search".equals(input.optString("choice"))))
                        WeatherAndMapService.refreshMapAfterChange(MainActivity.this);
                });
                return error;
            }catch(Exception e){return "请求无效";}
        }
        @JavascriptInterface public String timelineSession(){return Long.toString(Store.session());}
        @JavascriptInterface public String timelineApply(String raw){
            try{
                if(raw==null||raw.length()>180000)return "时间轴数据无效";
                String error=Store.applyTimeline(MainActivity.this,new JSONObject(raw));
                if(error.isEmpty())runOnUiThread(()->{TaskSystem.refresh(MainActivity.this,true);sync();});
                return error;
            }catch(Exception invalid){return "无法保存时间轴，请重新打开后再试";}
        }
        // Read-only cache per bridge. Any Store change invalidates the parsed graph.
        private String travelSnapshot;
        private JSONObject travelState;
        @JavascriptInterface public synchronized int travelQuote(String origin,String destination,long depart){
            try{
                String snapshot=Store.load(MainActivity.this);
                if(!snapshot.equals(travelSnapshot)){
                    travelState=new JSONObject(snapshot);
                    travelSnapshot=snapshot;
                }
                return CampusRules.bookingTravel(travelState,new JSONObject(origin),new JSONObject(destination),depart,System.currentTimeMillis(),java.time.ZoneId.systemDefault());
            }catch(Exception invalid){return -1;}
        }
        @JavascriptInterface public String taskAdvice(String title,String deadline){
            try{
                JSONObject state=new JSONObject(Store.load(MainActivity.this));
                JSONObject p=new JSONObject().put("title",title).put("kind","flex");
                if(!deadline.isEmpty())p.put("deadline",deadline);
                JSONObject match=ActionExecutor.matchingTodo(state,p,java.time.ZoneId.systemDefault());
                return LocalMlEngine.familyEstimate(state,title).put("match",match==null?"":match.getString("id")).toString();
            }catch(Exception error){return "{}";}
        }
        @JavascriptInterface public String durationEstimates(){
            try{return LocalMlEngine.taskEstimates(new JSONObject(Store.load(MainActivity.this)),
                System.currentTimeMillis(),ZoneId.systemDefault()).toString();}
            catch(Exception unavailable){return "{}";}
        }
        @JavascriptInterface public String pendingQuotaReasons(){
            try{return QuotaGoals.pendingReasons(new JSONObject(Store.load(MainActivity.this)),
                System.currentTimeMillis(),ZoneId.systemDefault()).toString();}
            catch(Exception unavailable){return "{}";}
        }
        @JavascriptInterface public String earlyReward(String id){
            try{return EarlyReward.offer(new JSONObject(Store.load(MainActivity.this)),id,
                System.currentTimeMillis(),ZoneId.systemDefault()).toString();}
            catch(Exception unavailable){return "{}";}
        }
        @JavascriptInterface public String deadlineUrgencies(){
            try{
                return LocalMlEngine.deadlineUrgencies(new JSONObject(Store.load(MainActivity.this)),
                    System.currentTimeMillis(),ZoneId.systemDefault()).toString();
            }catch(Exception unavailable){return "{}";}
        }
        @JavascriptInterface public String localPrediction(String id){
            try{
                JSONObject state=new JSONObject(Store.load(MainActivity.this));
                JSONObject task=TaskIntelligence.find(state.getJSONArray("tasks"),"id",id);
                if(task==null)return "{}";
                long now=System.currentTimeMillis();ZoneId zone=ZoneId.systemDefault();
                task.put("prev_course_focus",TaskIntelligence.previousFocus(TaskIntelligence.previousCourse(state,now)));
                return LocalMlEngine.predict(state.getJSONObject("ml_state"),task,state.getJSONObject("meta").getInt("energy"),now,zone)
                    .put("commute_min",CampusRules.commute(state,task,task.optLong("start",now),zone,CampusRules.badWeather(state,now))).toString();
            }catch(Exception e){return "{}";}
        }
        @JavascriptInterface public String aiStatus(){return AiCredentials.status(MainActivity.this).toString();}
        @JavascriptInterface public void configureAi(){runOnUiThread(()->ai.configure());}
        @JavascriptInterface public void requestAiPlan(String id,String payload){runOnUiThread(()->ai.request(id,payload,false));}
        @JavascriptInterface public void testAi(String id){runOnUiThread(()->ai.request(id,"{}",true));}
        @JavascriptInterface public void requestAiAction(String id,String payloadJson){runOnUiThread(()->ai.requestAction(id,payloadJson));}
        @JavascriptInterface public void pickLabImage(String token){runOnUiThread(()->openImagePicker(token));}
        @JavascriptInterface public void discardLabImage(String token){runOnUiThread(()->{
            if(token!=null&&token.equals(selectedImageToken)){selectedImage=null;selectedImageToken=null;}
        });}
        @JavascriptInterface public void requestLabImage(String id,String token,String group,String localNow,int slot,long configVersion){runOnUiThread(()->{
            String image=token!=null&&token.equals(selectedImageToken)?selectedImage:null;
            if(image!=null){selectedImage=null;selectedImageToken=null;}
            ai.requestImage(id,image,group,localNow,slot,configVersion);
        });}
        @JavascriptInterface public String rssSources(){
            try{return RssFeeds.sources(new JSONObject(Store.load(MainActivity.this)).getJSONObject("capsules").optJSONArray("rss_sources")).toString();}
            catch(Exception invalid){return "[]";}
        }
        @JavascriptInterface public String recordCapsuleConsent(boolean accepted) { String error=Store.consent(MainActivity.this, accepted);if(error.isEmpty())CapsuleFeedJob.schedule(MainActivity.this);return error; }
        @JavascriptInterface public void setSystemAlarm(int hour,int minute,String label){runOnUiThread(()->{
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59 || label == null || label.length() > 100) {
                message("请填写有效的闹钟时间");
                return;
            }
            Intent alarm = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute).putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false);
            try { startActivity(alarm); } catch (Exception unavailable) { message("此设备没有可设置闹钟的时钟应用"); }
        });}
        @JavascriptInterface public void cancelAi(String id){runOnUiThread(()->ai.cancel(id));}
        @JavascriptInterface public String loadState(){return Store.load(MainActivity.this);}
        @JavascriptInterface public boolean isCompetitionDemo(){return Store.inDemo(MainActivity.this);}
        @JavascriptInterface public String setCompetitionDemo(boolean enable){
            String error=Store.switchDemo(MainActivity.this,enable);
            if(error.isEmpty())runOnUiThread(()->{TaskSystem.refresh(MainActivity.this,false);CapsuleFeedJob.schedule(MainActivity.this);});
            return error;
        }
        @JavascriptInterface public String saveState(String state){String error=Store.save(MainActivity.this,state);if(error.isEmpty())runOnUiThread(()->TaskSystem.refresh(MainActivity.this,true));return error;}
        @JavascriptInterface public String saveStateIfCurrent(String expected,String state){String error=Store.saveIfCurrent(MainActivity.this,expected,state);if(error.isEmpty())runOnUiThread(()->TaskSystem.refresh(MainActivity.this,true));return error;}
        @JavascriptInterface public String completeTask(String id,boolean early){String error=Store.complete(MainActivity.this,id,early);if(error.isEmpty())runOnUiThread(()->TaskSystem.refresh(MainActivity.this,true));return error;}
        @JavascriptInterface public String widgetPreview(){
            long now=System.currentTimeMillis();
            TaskRules.Widget m=TaskRules.widget(Store.refreshTasks(MainActivity.this,now),now,Store.widgetWeather(MainActivity.this,now));
            try{return new JSONObject().put("mode",m.mode).put("weather",m.weather).put("status",m.status)
                .put("title",m.title).put("meta",m.meta).put("hint",m.hint).put("footer",m.footer)
                .put("progress",m.progress).put("urgent",m.urgent).put("button",m.button).put("completeId",m.completeId).toString();
            }catch(Exception unavailable){return "{}";}
        }
        @JavascriptInterface public String status(){
            try{JSONObject value=new JSONObject();value.put("notifications",TaskSystem.notificationsAllowed(MainActivity.this));value.put("exact",TaskSystem.exactAllowed(MainActivity.this));value.put("widgets",AppWidgetManager.getInstance(MainActivity.this).getAppWidgetIds(new ComponentName(MainActivity.this,NextWidget.class)).length);value.put("pinMessage",Store.prefs(MainActivity.this).getString("widgetPinMessage",""));return value.toString();}catch(Exception e){return "{}";}
        }
        @JavascriptInterface public void requestNotifications(){runOnUiThread(()->{
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED
                && !Store.prefs(MainActivity.this).getBoolean("askedNotification",false)){
                Store.prefs(MainActivity.this).edit().putBoolean("askedNotification",true).apply();requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},44);
            }else openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
        });}
        @JavascriptInterface public void requestExact(){runOnUiThread(()->{
            if(Build.VERSION.SDK_INT>=31&&!TaskSystem.exactAllowed(MainActivity.this))openSettings(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName())));
            else message("已允许准时提醒");
        });}
        @JavascriptInterface public void pinWidget(){runOnUiThread(()->widgetPin.start());}
        @JavascriptInterface public void showWidgetDiagnostics(){runOnUiThread(()->widgetPin.showDiagnostics());}
        @JavascriptInterface public void appSettings(){runOnUiThread(()->openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));}
        @JavascriptInterface public boolean copyWeeklyText(String text){
            if(text==null||text.isEmpty()||text.length()>3000)return false;
            try{
                android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("顺时周报",text));
                return true;
            }catch(RuntimeException unavailable){return false;}
        }
        @JavascriptInterface public String diagnosticReport(){
            try{return diagnosticSnapshot=buildDiagnosticReport();}
            catch(Exception unavailable){diagnosticSnapshot=null;return "";}
        }
        @JavascriptInterface public void closeDiagnostics(){diagnosticSnapshot=null;}
        @JavascriptInterface public String copyDiagnostics(){
            String snapshot=diagnosticSnapshot;
            if(snapshot==null)return "请先打开排障日志";
            try{DiagnosticLog.copy(MainActivity.this,snapshot);return "";}
            catch(Exception unavailable){return "复制失败，仍可直接导出 JSON 文件";}
        }
        @JavascriptInterface public void exportDiagnostics(boolean viewed){
            final String snapshot;
            try{
                snapshot=viewed?diagnosticSnapshot:buildDiagnosticReport();
                if(snapshot==null)throw new IOException();
            }catch(Exception unavailable){runOnUiThread(()->message("无法读取排障日志，请重试"));return;}
            runOnUiThread(()->startExport(DiagnosticLog.filename(),"application/json",snapshot));
        }
        @JavascriptInterface public void exportFile(String name,String type,String content){runOnUiThread(()->{
            if(content==null||content.length()>StateV2.MAX_JSON_LENGTH){message("请先完成当前文件保存操作");return;}
            String mime="text/csv".equals(type)?"text/csv":type.startsWith("text/calendar")?"text/calendar":"application/json";
            startExport(name,mime,content);
        });}
        @JavascriptInterface public void addCalendar(String title,long start,long end){runOnUiThread(()->{
            if(title==null||title.length()>100||start<=0||end<=start){message("请先安排任务时间");return;}
            Intent intent=new Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE,title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,start).putExtra(CalendarContract.EXTRA_EVENT_END_TIME,end);
            try{startActivity(intent);}catch(Exception e){message("未找到支持此操作的日历，可在设置中导出日历文件后手动导入。");}
        });}
    }
}
