package cn.shunshi.personal;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.CheckBox;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.json.JSONObject;
import org.json.JSONArray;

public final class AiController {
    private final Activity activity;
    private final Consumer<JSONObject> result;
    private final Runnable changed;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private String pendingId;
    private BailianHttp client;
    private boolean closed,configOpen;
    public AiController(Activity activity,Consumer<JSONObject> result,Runnable changed){this.activity=activity;this.result=result;this.changed=changed;}
    private int dp(int value){return (int)(value*activity.getResources().getDisplayMetrics().density+.5f);}
    private void label(LinearLayout layout,String text){TextView view=new TextView(activity);view.setText(text);view.setPadding(0,dp(12),0,dp(4));layout.addView(view);}
    private Spinner choices(LinearLayout layout,String[] labels,int selected){Spinner view=new Spinner(activity);ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,labels);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);view.setAdapter(adapter);view.setSelection(selected);layout.addView(view);return view;}
    private void listen(Spinner spinner,java.util.function.IntConsumer action){
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(android.widget.AdapterView<?> p){}
            public void onItemSelected(android.widget.AdapterView<?> p,View v,int i,long id){action.accept(i);}
        });
    }
    public void configure(){
        if(closed||activity.isFinishing()||configOpen)return;
        if(pendingId!=null){Toast.makeText(activity,"请先等待当前 AI 请求完成或取消。",Toast.LENGTH_LONG).show();return;}
        configOpen=true;
        LinearLayout layout=new LinearLayout(activity);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(dp(22),dp(8),dp(22),dp(16));
        label(layout,"服务商预设");Spinner provider=choices(layout,AiProfiles.PROVIDERS,0);
        label(layout,"已保存方案");String[] labels=new String[AiProfiles.LIMIT];
        for(int slot=0;slot<labels.length;slot++)labels[slot]="方案 "+(slot+1)+" · "+(AiCredentials.configured(activity,slot)?AiCredentials.model(activity,slot):"未配置");
        Spinner profile=choices(layout,labels,AiCredentials.active(activity));
        Button activate=new Button(activity);activate.setText("启用所选已保存方案");layout.addView(activate);
        label(layout,"支持 OpenAI 兼容的 Chat Completions 接口。地址、模型和 Key 需来自同一服务商。");
        label(layout,"API 地址（Base URL）");AutoCompleteTextView base=new AutoCompleteTextView(activity);base.setSingleLine(true);base.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);base.setText(AiCredentials.base(activity));layout.addView(base);
        label(layout,"可填写基础地址或完整 /chat/completions 地址，支持自定义 HTTPS 域名、路径和端口。");
        label(layout,"模型 ID（可以自行切换）");AutoCompleteTextView model=new AutoCompleteTextView(activity);model.setSingleLine(true);model.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);model.setText(AiCredentials.model(activity));layout.addView(model);
        label(layout,"API Key");EditText key=new EditText(activity);key.setSingleLine(true);key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);key.setSaveEnabled(false);key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);key.setHint(AiCredentials.status(activity).optBoolean("configured")?"已配置，地址不变时可留空沿用":"在手机上粘贴，不用发到聊天中");layout.addView(key);
        label(layout,"方案的 Key 由 Android Keystore 加密，不进入日程备份。切换服务地址需要重新填写该地址的 Key。");
        TextView destination=new TextView(activity);destination.setPadding(0,dp(12),0,dp(4));layout.addView(destination);
        label(layout,"你填写的接口会接收 Key。点击「AI 安排」还会发送待办标题、时长、优先级、截止时间、忙碌区间与时间偏好；备注不发送。「测试连接」只发送虚拟任务。两种调用都可能产生费用，排程需预览确认。");
        Button advancedButton=new Button(activity);advancedButton.setText("展开兼容选项");layout.addView(advancedButton);
        LinearLayout advanced=new LinearLayout(activity);advanced.setOrientation(LinearLayout.VERTICAL);advanced.setVisibility(View.GONE);layout.addView(advanced);
        AiRequestOptions initial=AiCredentials.options(activity);
        CheckBox jsonMode=new CheckBox(activity);jsonMode.setText("要求 JSON 输出（平台需支持）");jsonMode.setChecked(initial.jsonMode);advanced.addView(jsonMode);
        label(advanced,"关闭时通过提示词要求 JSON，适合多数兼容接口；开启会发送 JSON 模式参数。");
        String[] tokenValues={"auto","max_tokens","max_completion_tokens","none"};
        label(advanced,"输出长度参数");Spinner tokens=choices(advanced,new String[]{"自动选择（推荐）","max_tokens（兼容平台常用）","max_completion_tokens（OpenAI 新模型）","不发送长度限制（可能增加费用）"},java.util.Arrays.asList(tokenValues).indexOf(initial.tokenMode));
        String[] thinkingValues={"auto","default","off"};
        label(advanced,"思考参数");Spinner thinking=choices(advanced,new String[]{"自动（保留百炼已知型号设置）","不额外设置（由模型决定）","关闭思考（需支持 enable_thinking）"},java.util.Arrays.asList(thinkingValues).indexOf(initial.thinkingMode));
        label(advanced,"自动长度：OpenAI 官方用 max_completion_tokens，其他接口用 max_tokens。测试上限 1024，排程上限 4096 token；推理也可能占用额度。遇到参数错误可在此调整，每次请求不会自动重试。");
        advancedButton.setOnClickListener(v->{boolean open=advanced.getVisibility()==View.VISIBLE;advanced.setVisibility(open?View.GONE:View.VISIBLE);advancedButton.setText(open?"展开兼容选项":"收起兼容选项");});
        final String[] lastBase={AiCredentials.base(activity)};
        Runnable updateDestination=()->{try{
            int slot=profile.getSelectedItemPosition();
            String target=BailianEndpoint.normalize(base.getText().toString());
            destination.setText("请求发送到："+java.net.URI.create(target).getAuthority());
            if(!lastBase[0].equals(target)){key.setText("");jsonMode.setChecked(AiRequestOptions.defaults(target).jsonMode);tokens.setSelection(0);thinking.setSelection(0);lastBase[0]=target;}
            key.setHint(target.equals(AiCredentials.base(activity,slot))&&AiCredentials.configured(activity,slot)?"该方案已配置，可留空沿用":"粘贴此服务的 API Key");
        }catch(IllegalArgumentException invalid){destination.setText("请填写服务商提供的 HTTPS 接口地址");}};
        base.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){updateDestination.run();}public void afterTextChanged(android.text.Editable s){}});updateDestination.run();
        ScrollView scroll=new ScrollView(activity);scroll.addView(layout);
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle("配置 AI · OpenAI 兼容接口").setView(scroll).setPositiveButton("保存并启用",null).setNegativeButton("取消",null).setNeutralButton("清除所选 Key",(d,w)->{AiCredentials.clear(activity,profile.getSelectedItemPosition());changed.run();Toast.makeText(activity,"已清除所选方案的 Key",Toast.LENGTH_LONG).show();}).create();
        listen(provider,i->{if(i>0){base.setText(AiProfiles.BASES[i]);model.setText(AiProfiles.MODELS[i]);}});
        listen(profile,slot->{
            key.setText("");provider.setSelection(0);base.setText(AiCredentials.base(activity,slot));model.setText(AiCredentials.model(activity,slot));
            AiRequestOptions o=AiCredentials.options(activity,slot);
            jsonMode.setChecked(o.jsonMode);tokens.setSelection(java.util.Arrays.asList(tokenValues).indexOf(o.tokenMode));
            thinking.setSelection(java.util.Arrays.asList(thinkingValues).indexOf(o.thinkingMode));updateDestination.run();
        });
        activate.setOnClickListener(v->{try{AiCredentials.activate(activity,profile.getSelectedItemPosition());changed.run();dialog.dismiss();}
            catch(Exception e){Toast.makeText(activity,"此方案需要先保存有效 Key",Toast.LENGTH_LONG).show();}});
        dialog.setOnDismissListener(d->{key.setText("");configOpen=false;});dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{AiCredentials.save(activity,profile.getSelectedItemPosition(),base.getText().toString(),model.getText().toString(),key.getText().toString(),new AiRequestOptions(jsonMode.isChecked(),tokenValues[tokens.getSelectedItemPosition()],thinkingValues[thinking.getSelectedItemPosition()]));changed.run();dialog.dismiss();Toast.makeText(activity,"配置已保存，可点击测试连接",Toast.LENGTH_LONG).show();}
            catch(Exception error){Toast.makeText(activity,error instanceof IllegalArgumentException?error.getMessage():"保存失败，请重新填写 Key 或重试",Toast.LENGTH_LONG).show();}
        }));dialog.show();
    }
    private JSONObject event(String id,String kind,boolean ok,String message){JSONObject event=new JSONObject();try{event.put("id",id);event.put("kind",kind);event.put("ok",ok);event.put("message",message);}catch(Exception ignored){}return event;}
    public void request(String id,String raw,boolean test){
        requestInternal(id,raw,test,false,null,-1,0);
    }
    public void requestImage(String id,String image,String group,String localNow,int slot,long configVersion){
        try{
            JSONObject metadata=new JSONObject().put("action","universal_image").put("group",group).put("local_now",localNow);
            requestInternal(id,metadata.toString(),false,true,image,slot,configVersion);
        }catch(Exception error){
            rejectImage(id,"未能准备图片请求，请重新选图",error);
        }
    }
    private void rejectImage(String id,String message,Throwable problem){
        DiagnosticLog.record(activity,DiagnosticLog.forProfile(activity,"universal_image"),null,new IllegalArgumentException(message,problem));
        result.accept(event(id,"universal_image",false,message));
    }
    private void requestInternal(String id,String raw,boolean test,boolean actionRequest,String image,int imageSlot,long configVersion){
        final long session=Store.session();
        String kind=imageSlot>=0?"universal_image":test?"test":"plan";
        if(closed)return;
        if(id==null||!id.matches("[A-Za-z0-9_-]{1,100}"))return;
        if(pendingId!=null){
            String message="已有 AI 请求处理中，请等待或取消。";
            if(imageSlot>=0)rejectImage(id,message,null);else result.accept(event(id,kind,false,message));
            return;
        }
        final JSONObject payload;final AiCredentials.Connection initial;
        try{
            if(raw==null||raw.length()>(actionRequest?2500000:100000))throw new IllegalArgumentException("请求数据过多。");
            payload=new JSONObject(raw);
            String action = payload.optString("action");
            if (actionRequest) {
                if (!"capsule_rss".equals(action)&&!BailianHttp.isNewAction(action)) throw new IllegalArgumentException("不支持此 AI 功能。");
                kind = "capsule_rss".equals(action)?"capsule":action;
                if("universal_image".equals(action)){
                    if(imageSlot<0||image==null)throw new IllegalArgumentException("图片已失效，请重新选择后再发送");
                    if(imageSlot>=AiProfiles.LIMIT||configVersion!=AiCredentials.prefs(activity).getLong("configVersion",0))
                        throw new IllegalArgumentException("AI 方案已变化，请重新选图并确认发送模型");
                    payload.put("image_data_url",image);
                    AiSkillRouter.prepareImage(payload,new JSONObject(Store.load(activity)));
                }
            } else if(!test){
                if(!action.isEmpty()&&!"plan".equals(action))throw new IllegalArgumentException("不支持此 AI 功能。");
                JSONArray tasks=payload.getJSONArray("tasks");
                if(tasks.length()<1||tasks.length()>30)throw new IllegalArgumentException("一次 AI 安排支持 1 到 30 项普通待办。");
            }
            if (!actionRequest && !test && BailianHttp.isNewAction(action)) throw new IllegalArgumentException("请使用对应的 AI 功能入口。");
            initial="chat".equals(kind)?null:imageSlot>=0?AiCredentials.connection(activity,imageSlot):AiCredentials.connection(activity);
        }catch(Exception error){DiagnosticLog.record(activity,DiagnosticLog.forProfile(activity,kind),null,error);result.accept(event(id,kind,false,error instanceof IllegalArgumentException?error.getMessage():"请在 AI 配置中重新填写 API Key。"));return;}
        final String replyKind = kind;
        DiagnosticLog.Trace trace=new DiagnosticLog.Trace(replyKind);
        if(initial!=null)trace.configure(initial.base,initial.model,initial.key,initial.options);
        pendingId=id;final BailianHttp call=new BailianHttp();client=call;
        worker.execute(()->{
            JSONObject reply;
            JSONObject parsed=null;
            DiagnosticLog.Trace lastTrace=trace;
            Exception problem=null;
            boolean rss=false,localChat=false;
            try{
                long before=System.nanoTime();
                if("capsule".equals(replyKind)){
                    JSONObject state=new JSONObject(Store.load(activity));
                    JSONObject capsules=state.getJSONObject("capsules");
                    JSONArray topics=capsules.getJSONArray("topics");
                    payload.put("topics",topics);
                    if("capsule_rss".equals(payload.optString("action"))){
                        if(!CapsuleFeedJob.acquire())throw new IllegalArgumentException("已有 RSS 抓取正在处理");
                        rss=true;
                        payload.put("action","capsule").put("source",RssFeeds.latest(capsules.optJSONArray("rss_sources"),topics));
                        String day=RssFeeds.windowDay(state,System.currentTimeMillis(),java.time.ZoneId.systemDefault());
                        if(!day.isEmpty())Store.prefs(activity).edit().putString("capsuleFeedAttempt",day).apply();
                    }
                }
                if(!test)attachIntelligence(payload);
                if(session!=Store.session())throw new IllegalArgumentException("日程数据已切换");
                long localNanos=System.nanoTime()-before;
                JSONObject local="chat".equals(replyKind)?AiSkillRouter.singleCourseCancellation(payload,
                    java.time.Instant.parse(payload.getString("prediction_at")).toEpochMilli(),java.time.ZoneId.systemDefault()):null;
                if(local==null&&"chat".equals(replyKind))local=AiSkillRouter.localSuggestion(payload.optString("text"));
                localChat=local!=null;
                AiCredentials.Connection config=localChat?null:initial==null?AiCredentials.connection(activity):initial;
                String base=config==null?"":config.base, model=config==null?"":config.model, key=config==null?"":config.key;
                AiRequestOptions options=config==null?null:config.options;
                if(config!=null)trace.configure(base,model,key,options);
                JSONObject data=!localChat?call.call(base,model,key,payload,test,options,trace):
                    new JSONObject().put("proposal",local).put("ai_tokens",0);
                if("chat".equals(replyKind)&&session==Store.session()){
                    long started=System.nanoTime();
                    preflightChat(data,payload);
                    localNanos+=System.nanoTime()-started;
                    JSONObject proposal=data.getJSONObject("proposal");
                    String candidate=proposal.optString("repair_hint");
                    proposal.remove("repair_hint");
                    if(local==null&&proposal.has("operation_issue")&&session==Store.session()){
                        DiagnosticLog.record(activity,trace,data,null);
                        lastTrace=new DiagnosticLog.Trace("chat");
                        payload.put("chat_repair",new JSONObject().put("reason",proposal.getString("operation_issue")).put("candidate",candidate));
                        try{
                            JSONObject retry=call.call(base,model,key,payload,false,options,lastTrace,25000);
                            started=System.nanoTime();
                            preflightChat(retry,payload);
                            localNanos+=System.nanoTime()-started;
                            retry.getJSONObject("proposal").remove("repair_hint");
                            if(data.has("ai_tokens")&&retry.has("ai_tokens"))retry.put("ai_tokens",data.getInt("ai_tokens")+retry.getInt("ai_tokens"));
                            data=retry;
                        }catch(Exception failedRepair){
                            problem=failedRepair;
                            proposal.put("operation_issue",proposal.getString("operation_issue")+"。自动重试未能完成");
                        }
                    }
                }
                final JSONObject delivered=data;
                final double localMs=localNanos/1000000d;
                if(!test)Store.updateSession(activity,session,state->Store.benchmark(state,new JSONObject().put("id",id)
                    .put("action",replyKind).put("local_ms",localMs).put("at",System.currentTimeMillis())
                    .put("ai_tokens",delivered.isNull("ai_tokens")?JSONObject.NULL:delivered.getInt("ai_tokens")).put("accepted",JSONObject.NULL)));
                parsed=data;
                reply=event(id,replyKind,true,test?"连接成功":"AI 建议已生成");reply.put("data",data);
            }
            catch(Exception error){problem=error;String message=error instanceof BailianHttp.Failure||error instanceof IllegalArgumentException?error.getMessage():error instanceof java.net.SocketTimeoutException?"连接或生成超时，原日程未改变，请稍后重试。":error instanceof javax.net.ssl.SSLException?"HTTPS 证书校验失败，请检查接口地址、手机时间或服务商证书。":error instanceof java.net.UnknownHostException?"找不到接口服务器，请检查域名和网络连接。":"请求未完成，请检查网络、模型 ID 和 AI 配置。";reply=event(id,replyKind,false,message);}
            finally{
                if(rss)CapsuleFeedJob.release();
                if(!localChat||problem!=null)DiagnosticLog.record(activity,lastTrace,parsed,problem);
            }
            final JSONObject completed=reply;
            activity.runOnUiThread(()->{if(closed||!id.equals(pendingId))return;pendingId=null;client=null;if(!activity.isFinishing()&&session==Store.session())result.accept(completed);});
        });
    }
    private void preflightChat(JSONObject data,JSONObject payload)throws Exception{
        JSONObject latest=new JSONObject(Store.load(activity));
        ActionExecutor.preflight(latest,data.getJSONObject("proposal"),payload.optString("text"),
            System.currentTimeMillis(),java.time.ZoneId.systemDefault());
    }
    private void attachIntelligence(JSONObject payload)throws Exception{
        String action=payload.optString("action","plan");
        if(!"plan".equals(action)&&!"chat".equals(action)&&!"review_split".equals(action))return;
        JSONObject state=new JSONObject(Store.load(activity));
        long now=System.currentTimeMillis();java.time.ZoneId zone=java.time.ZoneId.systemDefault();
        if("chat".equals(action)){
            AiSkillRouter.prepare(payload,state,now,zone);
            return;
        }
        if("review_split".equals(action)){
            payload.remove("feedback_counts");
            if(payload.optBoolean("share_feedback"))payload.put("feedback_counts",TaskIntelligence.reviewFeedbackCounts(state));
            return;
        }
        AiSkillRouter.preparePlan(payload,state,now,zone);
    }
    public void requestAction(String id, String raw) {
        requestInternal(id,raw,false,true,null,-1,0);
    }
    public void cancel(String id){if(id!=null&&id.equals(pendingId)){pendingId=null;BailianHttp current=client;client=null;if(current!=null)current.cancel();}}
    public void close(){closed=true;pendingId=null;if(client!=null)client.cancel();worker.shutdownNow();}
}
