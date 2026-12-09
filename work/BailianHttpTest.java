package cn.shunshi.personal;

import android.content.SharedPreferences;
import org.json.JSONObject;
import org.json.JSONArray;
import javax.net.ssl.HttpsURLConnection;
import java.net.URL;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;

public class BailianHttpTest {
    static int tests;
    static final String CUSTOM="https://gateway.example.test:8443/provider/v1";
    static final String KEY="dummy-only-test-credential";
    static void check(boolean pass,String name){if(!pass)throw new AssertionError(name);tests++;}
    interface Action{void run()throws Exception;}
    static void reject(Action action,String name)throws Exception{boolean failed=false;try{action.run();}catch(IllegalArgumentException|BailianHttp.Failure expected){failed=true;}check(failed,name);}
    static class Fake extends HttpsURLConnection {
        int code;String reply;ByteArrayOutputStream sent=new ByteArrayOutputStream();boolean disconnected;
        Fake(int code,String reply)throws Exception{super(new URL(CUSTOM+"/chat/completions"));this.code=code;this.reply=reply;}
        public String getCipherSuite(){return "TEST";}public Certificate[] getLocalCertificates(){return null;}public Certificate[] getServerCertificates(){return null;}
        public void disconnect(){disconnected=true;}public boolean usingProxy(){return false;}public void connect(){}
        public int getResponseCode(){return code;}public OutputStream getOutputStream(){return sent;}
        public InputStream getInputStream(){return new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8));}
        public InputStream getErrorStream(){return getInputStream();}
        JSONObject request(){return new JSONObject(new String(sent.toByteArray(),StandardCharsets.UTF_8));}
    }
    static String envelope(Object content,String finish){return new JSONObject().put("model","chosen-model").put("choices",new JSONArray().put(new JSONObject().put("finish_reason",finish).put("message",new JSONObject().put("content",content).put("refusal",JSONObject.NULL)))).toString();}
    static String proposal(String id){return new JSONObject().put("order",new JSONArray().put(id)).put("reasons",new JSONObject()).put("advice","ok").toString();}
    public static void main(String[] args)throws Exception{
        String old=BailianEndpoint.DEFAULT_BASE;
        check(BailianEndpoint.normalize(old+"/chat/completions/").equals(old),"Full endpoint strips suffix once");
        check(BailianEndpoint.normalize(" HTTPS://API.OPENAI.COM:443/v1/ ").equals("https://api.openai.com/v1"),"Canonical scheme, host and default port");
        check(BailianEndpoint.normalize(CUSTOM).equals(CUSTOM),"Custom HTTPS path and port accepted");
        check(BailianEndpoint.normalize("https://api.example.test").equals("https://api.example.test"),"Root base supported without guessing /v1");
        check(BailianEndpoint.normalize("https://[::1]:8443/v1/").equals("https://[::1]:8443/v1"),"IPv6 HTTPS base");
        for(String bad:new String[]{"http://api.example.test/v1","https://user@api.example.test/v1","https://api.example.test/v1?key=secret","https://api.example.test/v1#fragment","https://api.example.test:0/v1","https://api.example.test:70000/v1","https://api.example.test/v1/responses","https://api.example.test/v1/messages","https://api.example.test/v1/chat/completions/chat/completions","my-key","",null})reject(()->BailianEndpoint.normalize(bad),"Reject unsafe or wrong API address");
        BailianEndpoint.requireFreshKey(old,old+"/chat/completions/","");check(true,"Canonical equivalent URL retains Key");
        reject(()->BailianEndpoint.requireFreshKey(old,CUSTOM,""),"Different host requires fresh Key");
        reject(()->BailianEndpoint.requireFreshKey(old,old+"/new-tenant",""),"Same host different API path requires fresh Key");
        BailianEndpoint.requireFreshKey(old,CUSTOM,KEY);check(true,"Explicit new Key allows endpoint change");
        BailianEndpoint.validateKey("opaque_credential~with+/==");check(true,"Bearer token characters accepted");
        for(String key:new String[]{"","Bearer abc","abc\r\nInjected: header","secret with spaces",null})reject(()->BailianEndpoint.validateKey(key),"Reject invalid or injected header credential");
        check(BailianEndpoint.model("vendor/model:free").equals("vendor/model:free"),"Routed model identifier supported");
        JSONObject payload=new JSONObject().put("tasks",new JSONArray().put(new JSONObject().put("id","one").put("title","PRIVATE_USER_TASK")));
        JSONObject legacy=BailianHttp.body(old,"deepseek-v4.1-flash",payload,false,AiRequestOptions.defaults(old));
        check(legacy.has("max_tokens")&&legacy.getJSONObject("response_format").getString("type").equals("json_object")&&!legacy.getBoolean("enable_thinking"),"Existing Bailian request defaults preserved");
        JSONObject generic=BailianHttp.body(CUSTOM,"deepseek-v4.1-flash",payload,false,AiRequestOptions.defaults(CUSTOM));
        check(generic.has("max_tokens")&&!generic.has("enable_thinking")&&!generic.has("response_format"),"Custom endpoint does not inherit provider-specific switches");
        String spoof="https://dashscope.aliyuncs.com.evil.test/v1";
        check(!BailianEndpoint.isBailian(spoof)&&!AiRequestOptions.defaults(spoof).jsonMode,"Host lookalike receives generic settings only");
        JSONObject official=BailianHttp.body("https://api.openai.com/v1","chosen-model",payload,false,AiRequestOptions.defaults("https://api.openai.com/v1"));
        check(official.has("max_completion_tokens")&&!official.has("max_tokens")&&!official.has("enable_thinking"),"OpenAI token parameter uses current API field");
        JSONObject explicit=BailianHttp.body(CUSTOM,"chosen-model",payload,false,new AiRequestOptions(true,"max_completion_tokens","off"));
        check(explicit.has("response_format")&&explicit.has("max_completion_tokens")&&!explicit.has("max_tokens")&&explicit.has("enable_thinking"),"Explicit compatibility switches honored");
        JSONObject minimal=BailianHttp.body(old,"deepseek-v4.1-flash",payload,false,new AiRequestOptions(false,"none","default"));
        check(!minimal.has("max_tokens")&&!minimal.has("max_completion_tokens")&&!minimal.has("enable_thinking")&&!minimal.has("response_format"),"Optional parameters can all be omitted");
        Fake good=new Fake(200,envelope(proposal("one"),"stop"));
        JSONObject result=new BailianHttp(url->{check(url.toString().equals(CUSTOM+"/chat/completions"),"Custom URL receives correct request suffix");return good;}).call(CUSTOM,"chosen-model",KEY,payload,false);
        check(result.getJSONObject("proposal").getJSONArray("order").getString(0).equals("one"),"Schedule JSON returned");
        check(good.getRequestProperty("Authorization").equals("Bearer "+KEY),"Credential only in header");
        check(!good.request().toString().contains(KEY),"Credential absent from model input");
        check(!good.getInstanceFollowRedirects()&&good.disconnected,"No redirect forwarding and connection closed");
        check(good.request().getString("model").equals("chosen-model"),"Never substitute configured model");
        for(int code:new int[]{400,401,402,403,404,422,429,500,302,307}){
            Fake failed=new Fake(code,"server echoed secret "+KEY);final int[] attempts={0};boolean rejected=false;
            try{new BailianHttp(url->{attempts[0]++;return failed;}).call(CUSTOM,"chosen-model",KEY,payload,false);}catch(BailianHttp.Failure expected){rejected=true;check(!expected.getMessage().contains(KEY),"Provider error does not expose echoed Key");}
            check(rejected&&failed.disconnected&&attempts[0]==1,"Explicit failure, closed connection, no automatic retries");
        }
        for(String param:new String[]{"max_completion_tokens","response_format","enable_thinking"}){
            Fake failed=new Fake(400,new JSONObject().put("error",new JSONObject().put("message","unsupported "+param+" "+KEY)).toString());
            try{new BailianHttp(url->failed).call(CUSTOM,"chosen-model",KEY,payload,false);throw new AssertionError("Expected error");}catch(BailianHttp.Failure expected){check(expected.getMessage().contains("兼容选项")&&!expected.getMessage().contains(KEY),"Parameter errors give actionable safe guidance");}
        }
        for(String reply:new String[]{envelope("not-json","stop"),envelope("{}","length"),envelope("","stop"),"{\"choices\":[]}","<html>wrong endpoint</html>","{\"choices\":[null]}",envelope(proposal("one")+" extra text","stop"),envelope("{}","content_filter")}){
            reject(()->new BailianHttp(url->new Fake(200,reply)).call(CUSTOM,"chosen-model",KEY,payload,false),"Malformed, truncated or empty output rejected");
        }
        for(Object content:new Object[]{"```json\n"+proposal("one")+"\n```",new JSONArray().put(new JSONObject().put("type","text").put("text",proposal("one")))}){
            JSONObject parsed=new BailianHttp(url->new Fake(200,envelope(content,"stop"))).call(CUSTOM,"chosen-model",KEY,payload,false);
            check(parsed.getJSONObject("proposal").has("order"),"Fenced JSON and text parts are accepted");
        }
        Fake ping=new Fake(200,envelope(proposal("connection-check"),"stop"));
        check(new BailianHttp(url->ping).call(CUSTOM,"chosen-model",KEY,payload,true).has("message"),"Connection test validates schedule contract");
        check(ping.request().toString().contains("connection-check")&&!ping.request().toString().contains("PRIVATE_USER_TASK"),"Connection test sends only synthetic task");
        reject(()->new BailianHttp(url->new Fake(200,envelope("OK","stop"))).call(CUSTOM,"chosen-model",KEY,payload,true),"Plain OK cannot masquerade as schedule compatibility");
        reject(()->new BailianHttp(url->new Fake(200,envelope(proposal("wrong-id"),"stop"))).call(CUSTOM,"chosen-model",KEY,payload,true),"Connection test rejects incorrect task IDs");
        BailianHttp cancelled=new BailianHttp(url->{throw new AssertionError("Cancelled request opened connection");});cancelled.cancel();reject(()->cancelled.call(CUSTOM,"chosen-model",KEY,payload,false),"Cancelled before connecting");
        scopedActions(old, payload);
        confirmationProtocol();
        singleOccurrenceProtocol();
        diagnostics();
        System.out.println("PASS "+tests+" API compatibility, credential routing, mock transport and response checks; no real API request made");
    }
    private static void diagnostics()throws Exception{
        JSONObject request=new JSONObject().put("action","chat").put("text","保留这个用户输入");
        AiRequestOptions options=AiRequestOptions.defaults(CUSTOM);
        String mapKey="fixture-map-value-993", bearer="unconfigured-bearer-991";
        java.util.List<String> secrets=java.util.Collections.singletonList(mapKey);
        java.util.Map<String,String> diag=new java.util.HashMap<>(),main=new java.util.HashMap<>();
        JSONObject full=StateV2.migrate("{\"version\":1,\"tasks\":[],\"custom\":{\"key\":\"保留普通字段\"}}");
        main.put("state",TaskArchive.compactJson(full));
        String original=main.get("state");

        JSONObject envelope=new JSONObject(envelope("{\"reply\":\"收到\"}","stop")).put("usage",new JSONObject().put("total_tokens",74));
        envelope.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            .put("reasoning_content",String.join("",java.util.Collections.nCopies(135000,"z"))+"完整结尾");
        Fake good=new Fake(200,envelope.toString());
        DiagnosticLog.Trace success=new DiagnosticLog.Trace("chat");
        JSONObject result=new BailianHttp(url->good).call(CUSTOM,"chosen-model",KEY,request,false,options,success);
        check(DiagnosticLog.save(diagnosticPrefs(diag),success,result,null,secrets),"Success is committed");
        JSONObject successRow=new JSONArray(diag.get("ai_traces")).getJSONObject(0);
        check(successRow.getString("request_body").equals(good.sent.toString("UTF-8"))&&successRow.getString("raw_response_body").equals(envelope.toString())
            &&successRow.getJSONObject("parsed_result").similar(result)&&successRow.getString("finish_reason").equals("stop")
            &&successRow.getInt("http_code")==200&&successRow.getBoolean("response_complete")&&successRow.isNull("exception_stack"),"Exact wire capture and final result, even over 128 KiB");

        Fake denied=new Fake(401,new JSONObject().put("error","Authorization: Bearer "+bearer+" / Map Key: "+mapKey+" / "+KEY).toString());
        DiagnosticLog.Trace failure=new DiagnosticLog.Trace("chat");
        try{
            new BailianHttp(url->denied).call(CUSTOM,"chosen-model",KEY,request,false,options,failure);
            throw new AssertionError("Expected authorization failure");
        }catch(BailianHttp.Failure expected){DiagnosticLog.save(diagnosticPrefs(diag),failure,null,expected,secrets);}
        JSONObject deniedRow=new JSONArray(diag.get("ai_traces")).getJSONObject(0);
        check(deniedRow.getInt("http_code")==401&&deniedRow.isNull("parsed_result")
            &&deniedRow.getString("request_body").equals(denied.sent.toString("UTF-8"))
            &&new JSONObject(deniedRow.getString("raw_response_body")).getString("error").contains("[REDACTED]")
            &&deniedRow.getString("exception_stack").contains("BailianHttp$Failure")
            &&!diag.get("ai_traces").contains(KEY)&&!diag.get("ai_traces").contains(mapKey)&&!diag.get("ai_traces").contains(bearer),
            "HTTP error retains the request, sanitized error body and exception stack");

        DiagnosticLog.Trace timeout=new DiagnosticLog.Trace("chat");
        try{
            new BailianHttp(url->{throw new java.net.SocketTimeoutException("test connection timed out "+KEY);})
                .call(CUSTOM,"chosen-model",KEY,request,false,options,timeout);
            throw new AssertionError("Expected timeout");
        }catch(java.net.SocketTimeoutException expected){DiagnosticLog.save(diagnosticPrefs(diag),timeout,null,expected,secrets);}
        JSONObject timed=new JSONArray(diag.get("ai_traces")).getJSONObject(0);
        check(timed.getInt("http_code")==-1&&timed.isNull("raw_response_body")&&timed.has("request_body")&&timed.isNull("parsed_result")
            &&timed.getString("exception_stack").contains("SocketTimeoutException")&&!timed.toString().contains(KEY),"Timeout recorded without an HTTP response");

        Fake broken=new Fake(200,""){
            @Override public InputStream getInputStream(){
                return new InputStream(){
                    private boolean first=true;
                    @Override public int read()throws IOException{throw new IOException("unexpected single byte read");}
                    @Override public int read(byte[] output,int offset,int length)throws IOException{
                        if(!first)throw new java.net.SocketTimeoutException("timed out after receiving bytes");
                        first=false;
                        byte[] chunk=("保留已收到的文字 Authorization: Bearer "+bearer).getBytes(StandardCharsets.UTF_8);
                        System.arraycopy(chunk,0,output,offset,chunk.length);
                        return chunk.length;
                    }
                };
            }
        };
        DiagnosticLog.Trace streaming=new DiagnosticLog.Trace("chat");
        try{
            new BailianHttp(url->broken).call(CUSTOM,"chosen-model",KEY,request,false,options,streaming);
            throw new AssertionError("Expected streaming timeout");
        }catch(java.net.SocketTimeoutException expected){DiagnosticLog.save(diagnosticPrefs(diag),streaming,null,expected,secrets);}
        JSONObject partial=new JSONArray(diag.get("ai_traces")).getJSONObject(0);
        check(partial.getInt("http_code")==200&&!partial.getBoolean("response_complete")&&partial.isNull("parsed_result")
            &&partial.getString("raw_response_body").contains("保留已收到的文字")&&!partial.toString().contains(bearer),
            "A partially read HTTP body is retained and sanitized");
        JSONObject withSecrets=new JSONObject(full.toString()).put("chat_example","Api Key: "+mapKey+" and Bearer "+bearer);
        JSONObject report=DiagnosticLog.assemble(new JSONObject(),new JSONObject(),new JSONArray(diag.get("ai_traces")),withSecrets,secrets);
        check(report.getJSONObject("full_state").getJSONObject("custom").getString("key").equals("保留普通字段")
            &&!report.toString().contains(bearer)&&!report.toString().contains(mapKey),"Full state shape and ordinary text survive secret masking");
        for(int n=0;n<5;n++)DiagnosticLog.save(diagnosticPrefs(diag),new DiagnosticLog.Trace("test-"+n),null,null,secrets);
        JSONArray recent=new JSONArray(diag.get("ai_traces"));
        check(DiagnosticLog.PREFS.equals("shunshi_diag")&&recent.length()==5&&recent.getJSONObject(0).getString("action").equals("test-4")
            &&recent.getJSONObject(4).getString("action").equals("test-0")&&main.size()==1&&main.get("state").equals(original)
            &&TaskArchive.MAX_BYTES==490000,"A separate five-entry ring leaves original state bytes and budget untouched");
    }
    private static SharedPreferences diagnosticPrefs(java.util.Map<String,String> values){
        return (SharedPreferences)java.lang.reflect.Proxy.newProxyInstance(BailianHttpTest.class.getClassLoader(),
            new Class<?>[]{SharedPreferences.class},(proxy,method,args)->{
                if(method.getName().equals("getString"))return values.getOrDefault(args[0],(String)args[1]);
                if(method.getName().equals("edit")){
                    java.util.Map<String,String> staged=new java.util.HashMap<>();
                    return java.lang.reflect.Proxy.newProxyInstance(BailianHttpTest.class.getClassLoader(),
                        new Class<?>[]{SharedPreferences.Editor.class},(editor,op,params)->{
                            if(op.getName().equals("putString")){staged.put((String)params[0],(String)params[1]);return editor;}
                            if(op.getName().equals("commit")){values.putAll(staged);return true;}
                            throw new AssertionError(op);
                        });
                }
                throw new AssertionError(method);
            });
    }
    static Object userContent(JSONObject body){return body.getJSONArray("messages").getJSONObject(1).get("content");}
    static JSONObject chatReply(String base,String model,JSONObject request,String response)throws Exception{
        return new BailianHttp(url->new Fake(200,envelope(response,"stop"))).call(base,model,KEY,request,false).getJSONObject("proposal");
    }
    static void singleOccurrenceProtocol()throws Exception{
        java.time.ZoneId zone=java.time.ZoneId.of("+08:00");
        long now=java.time.Instant.parse("2026-12-08T12:25:00Z").toEpochMilli();
        JSONObject state=StateV2.migrate("{\"version\":3,\"tasks\":[]}");
        JSONArray courses=state.getJSONArray("tasks");
        for(int i=0;i<2;i++){
            long start=java.time.LocalDateTime.parse(i==0?"2026-12-09T10:00":"2026-12-16T10:00").atZone(zone).toInstant().toEpochMilli();
            courses.put(new JSONObject().put("id","weekly-"+i).put("kind","fixed").put("title","C++面向对象")
                .put("start",start).put("end",start+100*60000).put("duration",100).put("repeatId","series-cpp"));
        }
        String first="明天的c++课不用上了", followup="取消这一次";
        JSONObject request=new JSONObject().put("action","chat").put("text",first);
        AiSkillRouter.prepare(request,state,now,zone);
        JSONObject direct=AiSkillRouter.singleCourseCancellation(request,now,zone);
        check(direct!=null&&direct.getJSONArray("actions").getJSONObject(0).getJSONObject("params")
            .getString("task_id").equals("weekly-0"),"A dated cancellation already names a single course occurrence");
        String question="明天12月9日10:00-11:40的「C++面向对象」是要取消这一次，还是以后每周三的这门课都取消？";
        JSONObject parsed=null;
        for(String providerAnswer:new String[]{"clarification: "+question,
            new JSONObject().put("clarification","clarification： "+question).toString(),
            "{\"clarification\":\""+question+"\"","**clarification:** "+question}){
            parsed=chatReply(CUSTOM,"deepseek-v4.1-flash",request,providerAnswer);
            check(parsed.optBoolean("clarification")&&question.equals(parsed.getString("reply"))&&!parsed.has("operation_issue"),
                "Clarification is plain Chinese plus internal metadata across formats");
        }
        JSONArray history=new JSONArray().put(new JSONObject().put("role","user").put("at",now-120000).put("turn_id","course-turn")
            .put("content",first)).put(new JSONObject().put("role","assistant").put("at",now-60000).put("turn_id","course-turn")
            .put("clarification",parsed.getBoolean("clarification")).put("content",parsed.getString("reply")));
        long next=now+60000;
        request.put("text",followup).put("history",history);
        AiSkillRouter.prepare(request,state,next,zone);
        JSONArray wire=new JSONObject((String)userContent(BailianHttp.body("deepseek-v4.1-flash",request,false))).getJSONArray("dialogue_history");
        check(wire.length()==2&&wire.getJSONObject(1).getBoolean("clarification")&&wire.getJSONObject(1).getString("content").equals(question),
            "The immediately preceding clarification survives preparation and request construction");
        JSONObject confirmed=AiSkillRouter.singleCourseCancellation(request,next,zone);
        ActionExecutor.preflight(state,confirmed,followup,next,zone);
        check(confirmed.getJSONArray("actions").length()==1&&"cancel_course".equals(confirmed.getJSONArray("actions").getJSONObject(0)
            .getString("type"))&&!courses.getJSONObject(0).optBoolean("cancelled"),"One precise answer produces a confirmation card before any write");
        long afterMidnight=now+4*60*60000;
        history.getJSONObject(0).put("at",afterMidnight-40*60000);
        history.getJSONObject(1).put("at",afterMidnight-39*60000);
        request.put("history",history);
        AiSkillRouter.prepare(request,state,afterMidnight,zone);
        check(AiSkillRouter.singleCourseCancellation(request,afterMidnight,zone)!=null,"Relative date stays anchored to the original turn across midnight");
        history.getJSONObject(0).put("at",now-120000);
        history.getJSONObject(1).put("at",now-60000);
        request.put("history",history).put("text","是");
        check(AiSkillRouter.singleCourseCancellation(request,next,zone)==null,"Yes cannot choose between two alternatives");
        history.getJSONObject(1).put("content","明天不用上这节课，是否保留日程？");
        check(AiSkillRouter.singleCourseCancellation(request,next,zone)==null,"Yes to retaining a session cannot propose cancellation");
        history.getJSONObject(1).put("content","只取消明天这一次课，可以吗？");
        request.put("history",history);
        check(AiSkillRouter.singleCourseCancellation(request,next,zone)!=null,"Yes resolves an unambiguous yes-or-no cancellation question");
        request.put("text",first);
        JSONArray scheduled=request.getJSONArray("upcoming_schedule");
        scheduled.put(new JSONObject(scheduled.getJSONObject(0).toString()).put("id","same-day-second"));
        check(AiSkillRouter.singleCourseCancellation(request,now,zone)==null,"Two matching sessions require clarification");
        scheduled.remove(scheduled.length()-1);
        request.put("text","明天的C++课和英语课都不用上了");
        check(AiSkillRouter.singleCourseCancellation(request,next,zone)==null,"Compound cancellations are not guessed");
        ActionExecutor.apply(state,confirmed.getJSONArray("actions"),next,zone);
        JSONArray after=state.getJSONArray("tasks");
        check(after.getJSONObject(0).optBoolean("cancelled")&&!after.getJSONObject(1).optBoolean("cancelled"),
            "Confirmed cancellation affects only one occurrence of the repeating class");
        System.out.println("PASS dated single-course cancellation and clarification round trip");
    }
    static void confirmationProtocol()throws Exception{
        long now=java.time.Instant.parse("2026-12-08T07:45:00Z").toEpochMilli();
        java.time.ZoneId zone=java.time.ZoneId.of("+08:00");
        JSONObject state=StateV2.migrate("{\"version\":3,\"tasks\":[]}");
        state.getJSONArray("tasks").put(new JSONObject().put("id","lab-fixture").put("title","实验讨论课").put("kind","fixed")
            .put("start",now+15*60000).put("end",now+75*60000).put("duration",60).put("note","")
            .put("location","综合实验楼"));
        state.getJSONArray("chat_messages").put(new JSONObject().put("role","ai").put("at",now-120000)
            .put("actions_applied",1).put("actions_applied_summaries",new JSONArray().put("设置提醒")));
        JSONArray past=new JSONArray().put(new JSONObject().put("role","user").put("at",now-240000)
            .put("content","把备注写成 402"))
            .put(new JSONObject().put("role","assistant").put("at",now-180000)
                .put("content","[15:42] 改好了。[用户已确认执行：虚构操作]"));
        JSONObject request=new JSONObject().put("action","chat").put("text","搞错了是403").put("history",past);
        AiSkillRouter.prepare(request,state,now,zone);
        String model="deepseek-v4.1-flash";
        for(String base:new String[]{BailianEndpoint.DEFAULT_BASE,CUSTOM,"https://api.openai.com/v1"}){
            JSONObject wire=BailianHttp.body(base,model,request,false,new AiRequestOptions(true,"none","default"));
            JSONObject context=new JSONObject((String)userContent(wire));
            check(!wire.has("tools")&&!wire.has("response_format")&&!wire.toString().contains("用户已确认执行")
                &&!wire.toString().contains("[15:42]")&&context.getJSONArray("operation_history").getJSONObject(0).getString("status").equals("applied")
                &&context.getBoolean("action_expected"),"Standard two-message request isolates real receipts from dialogue");
        }
        JSONObject fake=chatReply(CUSTOM,model,request,"[15:45] 改好了，备注已更新为 403。\n[用户已确认执行：改备注]");
        check(fake.has("operation_issue")&&!fake.has("actions")&&!fake.getString("reply").contains("改好了"),"Fabricated receipt cannot look like success");
        String update="{\"reply\":\"[15:45] 已经更新\",\"actions\":[{\"type\":\"update_task\",\"summary\":\"备注改为 403\",\"params\":{\"task_id\":\"lab-fixture\",\"note\":\"综合实验楼 403\"}}]}";
        JSONObject card=chatReply(CUSTOM,model,request,update);
        ActionExecutor.preflight(state,card,"搞错了是403",now,zone);
        check(card.getJSONArray("actions").length()==1&&!card.has("operation_issue")&&!card.getString("reply").contains("已经更新")
            &&state.getJSONArray("tasks").getJSONObject(0).getString("note").isEmpty(),"Validated correction yields a card without modifying state");
        request.put("text","可以");
        past.getJSONObject(0).put("content","把实验报告放进周四水课，90分钟");
        past.getJSONObject(1).put("content","建议放进周四的水课，可以吗？");
        request.put("history",past);
        for(String bad:new String[]{"已把实验报告按90分钟放进周四水课。","{\"reply\":\"已放进周四的水课\",\"actions\":[",
            "{\"reply\":\"好，已安排\",\"actions\":[{\"type\":\"update_task\",\"params\":{\"task_id\":\"不存在\",\"note\":\"建议\"}}]}"}){
            JSONObject answer=chatReply(CUSTOM,model,request,bad);
            check(answer.has("operation_issue")&&!answer.has("actions")&&!answer.getString("reply").contains("已放进")
                &&!answer.getString("reply").contains("请再说一次"),"Assent failures are visible and never claim a write");
        }
        request.put("chat_repair",new JSONObject().put("reason","动作破损"));
        String plan="{\"reply\":\"请确认\",\"actions\":[{\"type\":\"create_task\",\"summary\":\"周四安排实验报告\",\"params\":{\"title\":\"实验报告\",\"kind\":\"flex\",\"duration\":90,\"start\":\"2026-12-10T14:00\",\"end\":\"2026-12-10T15:30\"}}]}";
        JSONObject planned=chatReply(CUSTOM,model,request,plan);
        ActionExecutor.preflight(state,planned,"可以",now,zone);
        check(planned.getJSONArray("actions").getJSONObject(0).getJSONObject("params").getInt("duration")==90,"Repair can recover a confirmable 90-minute task");
        check(!chatReply(CUSTOM,model,request,"{\"clarification\":\"哪一节课？\"}").has("operation_issue"),
            "An explicit clarification does not force a fabricated action");
    }
    static void scopedActions(String base,JSONObject legacy)throws Exception{
        String model="deepseek-v4.1-flash";
        String image="data:image/jpeg;base64,/9j/2Q==";
        JSONObject photo=new JSONObject().put("action","universal_image").put("group","第 2 组")
            .put("image_data_url",image).put("unrelated","PRIVATE_PHOTO");
        String photoReply=new JSONObject().put("entries",new JSONArray().put(new JSONObject()
            .put("title","物理实验").put("kind","fixed").put("duration",150)
            .put("start","2026-12-02T14:00").put("end","2026-12-02T16:30").put("location","B302"))).toString();
        Fake photoServer=new Fake(200,envelope(photoReply,"stop"));
        JSONObject result=new BailianHttp(url->photoServer).call(base,model,KEY,photo,false);
        JSONArray parts=(JSONArray)userContent(photoServer.request());
        check(parts.getJSONObject(0).getString("type").equals("text")&&parts.getJSONObject(0).getString("text").contains("第 2 组"),"Optional filter is a text part");
        check(parts.getJSONObject(1).getJSONObject("image_url").getString("url").equals(image),"JPEG is inside the image_url part");
        check(result.getJSONObject("proposal").getJSONArray("entries").length()==1
            &&photoServer.request().getString("model").equals(model)&&!photoServer.request().toString().contains("PRIVATE_PHOTO"),"Current image response and scoped input");
        check(!photoServer.request().has("response_format"),"Image request uses portable multimodal messages without JSON mode switch");
        check(!BailianHttp.body(base,model,photo,false,new AiRequestOptions(true,"auto","auto")).has("response_format"),
            "Explicit JSON mode for text does not break visual providers");
        byte[] oversized=new byte[BailianHttp.MAX_IMAGE_BYTES+1];
        oversized[0]=(byte)0xff;oversized[1]=(byte)0xd8;
        oversized[oversized.length-2]=(byte)0xff;oversized[oversized.length-1]=(byte)0xd9;
        String large=BailianHttp.IMAGE_PREFIX+java.util.Base64.getEncoder().encodeToString(oversized);
        for(String badImage:new String[]{"https://example.test/a.jpg","data:image/jpeg;base64,aW52YWxpZA==",
            "data:image/jpeg;base64,/9gAAA==",large})
            reject(()->BailianHttp.body(model,new JSONObject(photo.toString()).put("image_data_url",badImage),false),"Image must be a local JPEG");
        Fake unsupported=new Fake(400,new JSONObject().put("error","image_url: only supports text").toString());
        DiagnosticLog.Trace trace=new DiagnosticLog.Trace("universal_image");
        try{
            new BailianHttp(url->unsupported).call(base,"text-fixture-model",KEY,photo,false,AiRequestOptions.defaults(base),trace);
            throw new AssertionError("Text-only fixture must reject image input");
        }catch(BailianHttp.Failure expected){
            JSONObject row=trace.snapshot(null,expected,java.util.Collections.singletonList(KEY));
            check(expected.getMessage().contains("视觉模型")&&"universal_image".equals(row.getString("action"))
                &&"text-fixture-model".equals(row.getString("model"))&&row.getInt("http_code")==400
                &&row.getString("request_body").contains("image_url")&&row.getString("raw_response_body").equals(unsupported.reply)
                &&row.isNull("parsed_result")&&!row.toString().contains(KEY),"Vision errors are actionable and preserve a redacted trace");
        }
        for(String retired:new String[]{"lab_image","create"})
            reject(()->BailianHttp.body(model,new JSONObject().put("action",retired),false),"Retired protocol is rejected");

        JSONArray dictionary=new JSONArray().put(new JSONObject().put("term","早八").put("meaning","08:00 的课"))
            .put(new JSONObject().put("term","电瓶").put("meaning","PRIVATE_DEFINITION"));
        JSONObject chat=new JSONObject().put("action","chat").put("text","我的早八是什么？").put("slang_dict",dictionary)
            .put("history",new JSONArray().put("PRIVATE_CHAT")).put("tasks",legacy.getJSONArray("tasks"));
        JSONObject chatBody=BailianHttp.body(base,model,chat,false,new AiRequestOptions(false,"auto","auto"));
        JSONObject user=new JSONObject((String)userContent(chatBody));
        check(!chatBody.has("response_format"),"Compatible providers may omit the JSON mode parameter");
        check(user.getJSONArray("matched_slang").length()==1&&user.getJSONArray("slang_dict").length()==2
            &&!user.toString().contains("PRIVATE_CHAT")&&!user.toString().contains("PRIVATE_USER_TASK"),
            "Confirmed glossary and matches are sent without unrelated data");
        chat.put("text","普通聊天");
        user=new JSONObject((String)userContent(BailianHttp.body(model,chat,false)));
        check(!user.has("matched_slang")&&user.getJSONArray("slang_dict").length()==2
            &&user.has("upcoming_schedule")&&user.has("open_todos"),"Full confirmed glossary supports model-side inference without a keyword hit");
        String chatResult=new JSONObject().put("reply","好的。\n开始吧！").put("schedule_draft",JSONObject.NULL)
            .put("quote","先做两分钟").put("slang_question","什么意思？").toString();
        result=new BailianHttp(url->new Fake(200,envelope(chatResult,"stop"))).call(base,model,KEY,chat,false);
        check(result.getJSONObject("proposal").getString("quote").equals("先做两分钟"),"Structured chat reply preserves optional fields");
        for(String question:new String[]{"可以在校园路线中加入这个地点","有ABCD四栋，不过距离比较近"}){
            chat.put("text",question);
            for(String raw:new String[]{"请告诉我楼栋名称", "{\"slang_question\":\"请告诉我楼栋名称\"}",
                "{\"reply\":\"请告诉我楼栋名称\n和入口\",\"actions\":[", "说明 {\"reply\":\"请告诉我楼栋名称\"} 完毕"}){
                JSONObject visible=chatReply(base,model,chat,raw);
                check(!visible.has("actions")&&(raw.contains("actions")?visible.has("operation_issue"):
                    visible.getString("reply").contains("请告诉我楼栋名称")),"Plain clarification works and damaged mutations are explicit");
            }
        }
        JSONObject broken=chatReply(base,model,chat,"{\"actions\":[{\"summary\":\"旧建议\"}],\"reply\":\"好的，按步行推算大约 6 分钟\"");
        check(broken.has("operation_issue")&&!broken.has("actions")&&broken.getString("reply").contains("没有写入"),"Broken action is explicit even when actions came first");
        String fence="```";
        String wrapped=" \uFEFF \r\n"+fence+"JSON\r\n"+chatResult+"\r\n"+fence+" ";
        check(new BailianHttp(url->new Fake(200,envelope(wrapped,"stop"))).call(base,model,KEY,chat,false)
            .getJSONObject("proposal").getString("reply").startsWith("好的"),"BOM and one full code fence accepted");
        Fake slow=new Fake(200,envelope(chatResult,"stop")){
            @Override public InputStream getInputStream(){return new InputStream(){
                public int read(){
                    try{Thread.sleep(50);}catch(InterruptedException stopped){Thread.currentThread().interrupt();return -1;}
                    return 32;
                }
            };}
        };
        try{new BailianHttp(url->slow,120).call(base,model,KEY,chat,false);throw new AssertionError("total timeout required");}
        catch(BailianHttp.Failure timeout){check(timeout.getMessage().contains("总时限"),"Trickling response is bounded by total timeout");}
        JSONObject life=new JSONObject().put("action","chat").put("text","精力调到五").put("life",new JSONObject().put("meta",new JSONObject().put("energy",7)))
            .put("upcoming_schedule",new JSONArray().put("UNRELATED"));
        JSONArray lifeMessages=BailianHttp.body(model,life,false).getJSONArray("messages");
        String lifeRequest=lifeMessages.toString();
        check(lifeRequest.contains("set_energy")&&lifeRequest.contains("create_task")&&lifeRequest.contains("redeem")&&lifeRequest.contains("create_review")&&lifeRequest.contains("纯闲聊")
            &&!lifeRequest.contains("UNRELATED"),"All five skills are available; malformed rows are skipped");
        JSONObject energyAction=new JSONObject().put("type","set_energy").put("summary","把精力调到五").put("params",new JSONObject().put("value",5));
        JSONObject proposal=new JSONObject().put("reply","请确认").put("actions",new JSONArray().put(energyAction));
        check(new BailianHttp(url->new Fake(200,envelope(proposal.toString(),"stop"))).call(base,model,KEY,life,false)
            .getJSONObject("proposal").getJSONArray("actions").length()==1,"Typed actions pass through on the correct route");
        JSONObject actionOnly=new JSONObject().put("actions",proposal.getJSONArray("actions"));
        JSONObject synthesized=chatReply(base,model,chat,actionOnly.toString());
        check(synthesized.getJSONArray("actions").length()==1&&synthesized.getString("reply").contains(energyAction.getString("summary")),"Action-only reply is synthesized");
        check(chatReply(base,model,chat,"好的，建议如下：\n"+actionOnly+" 请核对。").getJSONArray("actions").length()==1,
            "Natural language around action-only JSON preserves the card");
        check(chatReply(base,model,chat,new JSONObject().put("schedule_draft",new JSONObject().put("title","练习")).toString())
            .getString("reply").contains("练习"),"Draft-only reply is synthesized");
        JSONObject narrative=chatReply(base,model,chat,"[{\"title\":\"练习\",\"repair_hint\":\"PRIVATE_REPAIR\"}]");
        check(narrative.getString("reply").contains("练习")&&!narrative.toString().contains("PRIVATE_REPAIR")
            &&!narrative.getString("reply").contains("title"),"Readable schedule omits internal fields");
        String timestamped="[09:15] 今日可安排阅读。\n\n稍后有**练习**，请留出路程。";
        for(String body:new String[]{timestamped,"<think>内部草稿</think>"+timestamped}){
            JSONObject shown=chatReply(base,model,chat,body);
            check(shown.length()==1&&timestamped.substring(8).equals(shown.getString("reply")),"Prose survives without the forged timestamp");
        }
        check(chatReply(base,model,chat,"[{\"计划\":\"练习\"}]").getString("reply").contains("练习"),"Structured schedule rendered as text");
        JSONObject partial=new BailianHttp(url->new Fake(200,envelope("{\"actions\":[{\"summary\":\"整理复习资料\",","length")))
            .call(base,model,KEY,chat,false).getJSONObject("proposal");
        check(partial.getString("repair_hint").contains("整理复习资料")&&partial.has("operation_issue")&&!partial.has("actions"),"Length fallback recovers text without trusting truncated actions");
        check(chatReply(base,model,chat,proposal.toString()).has("actions"),"Valid action survives unrecognized wording");
        energyAction.getJSONObject("params").put("value",11);
        check(!chatReply(base,model,life,proposal.toString()).has("actions"),"Reject energy outside 1 to 10");
        energyAction.getJSONObject("params").put("value",5).put("other",true);
        check(!chatReply(base,model,life,proposal.toString()).has("actions"),"Reject unexpected action keys");
        JSONObject capsule=new JSONObject().put("action","capsule").put("source","胶囊的原始材料").put("history","PRIVATE_HISTORY")
            .put("topics",new JSONArray().put("AI大模型").put("新模型"));
        JSONArray cards=new JSONArray();
        for(int i=0;i<3;i++)cards.put(new JSONObject().put("title","短卡"+i).put("summary","要点"+i));
        Fake capsuleServer=new Fake(200,envelope(new JSONObject().put("cards",cards).toString(),"stop"));
        result=new BailianHttp(url->capsuleServer).call(base,model,KEY,capsule,false);
        check(result.getJSONObject("proposal").getJSONArray("cards").length()==3
            &&!capsuleServer.request().toString().contains("PRIVATE_HISTORY"),"Exactly three cards from the supplied material");
        JSONObject capsuleContext=new JSONObject((String)userContent(capsuleServer.request()));
        check(capsuleContext.getJSONArray("topics").getString(1).equals("新模型")
            &&capsuleServer.request().getJSONArray("messages").getJSONObject(0).getString("content").contains("相关条目不足"),
            "Capsule request includes interests and a grounded fallback");
        reject(()->new BailianHttp(url->new Fake(200,envelope("{\"cards\":[]}", "stop"))).call(base,model,KEY,capsule,false),"Reject wrong capsule count");
        JSONArray reviewPieces=new JSONArray();
        for(String kind:new String[]{"concept","quiz","mistakes"})reviewPieces.put(new JSONObject().put("kind",kind).put("title",kind).put("duration",20));
        JSONObject review=new JSONObject().put("action","review_split").put("goal","准备高数测验").put("history","PRIVATE_LOG");
        String reviewResult=new JSONObject().put("pieces",reviewPieces).toString();
        JSONObject metered=new JSONObject(envelope(reviewResult,"stop")).put("usage",new JSONObject().put("total_tokens",123));
        Fake reviewServer=new Fake(200,metered.put("choices",new JSONObject(envelope(fence+"json\n"+reviewResult+"\n"+fence,"stop")).getJSONArray("choices")).toString());
        result=new BailianHttp(url->reviewServer).call(base,model,KEY,review,false);
        check(result.getInt("ai_tokens")==123&&result.getJSONObject("proposal").getJSONArray("pieces").length()==3
            &&!reviewServer.request().toString().contains("PRIVATE_LOG"),"Review shape and provider token count, raw history excluded");
        reviewPieces.getJSONObject(2).put("kind","quiz");
        String invalidReview=new JSONObject().put("pieces",reviewPieces).toString();
        reject(()->new BailianHttp(url->new Fake(200,envelope(invalidReview,"stop"))).call(base,model,KEY,review,false),"Duplicate review type rejected");
        JSONObject plan=new JSONObject(legacy.toString()).put("local_priors",new JSONArray().put(new JSONObject()
            .put("id","one").put("pred_duration_min",42).put("mu",42).put("sigma",7).put("procrastination_risk",.7)));
        JSONObject priors=new JSONObject((String)userContent(BailianHttp.body(model,plan,false)));
        JSONObject first=priors.getJSONArray("local_priors").getJSONObject(0);
        check(first.getInt("mu")==42&&first.getInt("sigma")==7,"Mean and sigma reach plan input");
        JSONArray todos=new JSONArray();
        for(int i=0;i<24;i++)todos.put(new JSONObject().put("id","todo"+i).put("title","打印").put("kind","flex")
            .put("duration",20).put("done",false).put("note","PRIVATE_NOTE"));
        todos.put(new JSONObject().put("kind","flex").put("done",true));
        JSONObject intake=new JSONObject().put("action","chat").put("text","把打印再加十分钟").put("open_todos",todos);
        JSONArray compact=new JSONObject((String)userContent(BailianHttp.body(model,intake,false))).getJSONArray("open_todos");
        check(compact.length()==24&&compact.getJSONObject(0).getString("id").equals("todo23")&&!compact.toString().contains("PRIVATE_NOTE"),"All open todos are available with scoped fields");
        JSONArray history=new JSONArray();
        long reference=java.time.Instant.parse("2026-12-02T05:10:00Z").toEpochMilli();
        for(int i=0;i<10;i++)history.put(new JSONObject().put("role",i%2==0?"user":"assistant")
            .put("at",reference-(10-i)*60000).put("content",i==2?String.join("",java.util.Collections.nCopies(450,"字")):"turn"+i).put("private","ignored"));
        history.put(new JSONObject().put("role","user").put("at",reference).put("turn_id","old").put("content","遗留失败提问"));
        history.put(new JSONObject().put("role","assistant").put("at",reference).put("turn_id","old").put("content","[13:10] 未收到可读正文，请重试。"));
        history.put(new JSONObject().put("role","user").put("at",reference-180*60000).put("content","我在爬山"));
        history.put(new JSONObject().put("role","assistant").put("content","旧消息无时间"));
        history.put(new JSONObject().put("role","user").put("at",reference+60000).put("content","未来消息"));
        history.put(new JSONObject().put("role","user").put("at",reference).put("content","失败的问题").put("failed",true));
        history.put(new JSONObject().put("role","assistant").put("at",reference).put("content","错误气泡"));
        history.put(new JSONObject().put("role","user").put("at",reference).put("content","悬空的问题"));
        JSONObject water=new JSONObject().put("id","w1").put("title","选修").put("start","2026-12-01T14:00")
            .put("end","2026-12-01T15:00").put("location","A 座").put("focus_level","water").put("ignored","private");
        intake.put("history",history).put("upcoming_schedule",new JSONArray().put(water))
            .put("prediction_at","2026-12-02T05:10:00Z").put("timezone","+08:00");
        JSONArray messages=BailianHttp.body(model,intake,false).getJSONArray("messages");
        JSONObject context=new JSONObject(messages.getJSONObject(1).getString("content"));
        JSONArray dialogue=context.getJSONArray("dialogue_history");
        check(messages.length()==2&&"user".equals(messages.getJSONObject(1).getString("role"))
            &&dialogue.length()==8&&dialogue.getJSONObject(0).getString("at").contains("13:02")
            &&dialogue.getJSONObject(0).getString("content").length()==400
            &&dialogue.getJSONObject(7).getString("content").equals("turn9")
            &&!messages.toString().contains("我在爬山")&&!messages.toString().contains("旧消息无时间")
            &&!messages.toString().contains("未来消息"),"History is bounded data, with time separate from message text");
        for(String residue:new String[]{"失败的问题","错误气泡","悬空的问题"})check(!messages.toString().contains(residue),"Failed turn isolated");
        intake.put("free_slots",new JSONArray().put(new JSONObject().put("start","2026-12-01T14:00")
            .put("end","2026-12-01T15:00").put("water_course",true))).put("breakMinutes",12);
        JSONArray slotMessages=BailianHttp.body(model,intake,false).getJSONArray("messages");
        JSONObject slotsContext=new JSONObject(slotMessages.getJSONObject(slotMessages.length()-1).getString("content"));
        check(slotsContext.getJSONArray("free_slots").getJSONObject(0).getBoolean("water_course")
            &&slotsContext.getInt("breakMinutes")==12,"Chat sends compact native free slots and breaks");
        JSONObject sentWater=context.getJSONArray("upcoming_schedule").getJSONObject(0);
        check(sentWater.getString("focus_level").equals("water")&&sentWater.getInt("weekday")==2&&!sentWater.has("ignored"),"Water course dates and minimal fields");
        JSONObject change=new JSONObject().put("task_id","todo23").put("start","2026-12-01T14:05").put("end","2026-12-01T14:35")
            .put("location","").put("note","确认前不写入").put("reason","水课空档");
        JSONObject changes=new JSONObject().put("reply","建议").put("schedule_updates",new JSONArray().put(change));
        check(new BailianHttp(url->new Fake(200,envelope(changes.toString(),"stop"))).call(base,model,KEY,intake,false)
            .getJSONObject("proposal").getJSONArray("actions").length()==1,"Valid update proposal is accepted");
        changes.getJSONArray("schedule_updates").put(change);
        check(chatReply(base,model,intake,changes.toString()).getJSONArray("actions").length()==1,"Duplicate update ids");
        changes.getJSONArray("schedule_updates").remove(1);
        change.put("task_id","unseen");
        check(!chatReply(base,model,intake,changes.toString()).has("actions"),"Unseen update id");
        change.put("task_id","todo23").put("end","2026-12-01T14:00");
        check(!chatReply(base,model,intake,changes.toString()).has("actions"),"Reversed update times");
        JSONObject match=new JSONObject().put("status","extend_duration").put("matched_task_id","todo23").put("suggested_extra_min",10).put("reason","同一任务");
        JSONObject colloquial=new JSONObject(intake.toString()).put("text","把抄写实验报告和背诵free talk安排在周四的水课上，现在我打算完成计组作业，请重新为我编排");
        JSONObject move=new JSONObject().put("task_id","todo23").put("start","2026-12-03 14:00:00")
            .put("end","2026-12-03T14:30:00.123").put("location",JSONObject.NULL).put("reason","水课");
        JSONObject goal=new JSONObject().put("title","校园跑").put("total_count",10).put("weekend_window","08:00-21:00");
        JSONArray mixed=new JSONArray().put(new JSONObject().put("type","reschedule").put("summary","安排水课任务")
            .put("params",new JSONObject().put("items",new JSONArray().put(new JSONObject(move.toString()).put("priority",2)))))
            .put(new JSONObject().put("type","set_energy").put("summary","按要求调整精力").put("params",new JSONObject().put("value",999)))
            .put(new JSONObject().put("type","save_quota_goal").put("summary","设置目标").put("params",goal))
            .put(new JSONObject().put("type","save_quote").put("summary","收藏决心").put("params",new JSONObject().put("text","先写作业")));
        JSONObject modelReply=new JSONObject().put("reply","先做计组作业，再看这里的 \"{水课}\"。")
            .put("actions",mixed).put("schedule_updates",new JSONArray().put(move).put(new JSONObject().put("task_id","missing")))
            .put("schedule_draft",new JSONObject().put("title","背诵 free talk").put("priority","").put("duration",JSONObject.NULL)
                .put("deadline","2026-12-03 15:00:00.001"));
        JSONObject embedded=chatReply(base,model,colloquial,"动作示例："+modelReply+" 请确认。");
        check(embedded.getJSONArray("actions").length()==3,"Surrounding prose retains vetted actions");
        JSONObject cleaned=chatReply(base,model,colloquial,modelReply.toString());
        JSONArray safe=cleaned.getJSONArray("actions");
        check(safe.length()==3&&"save_quote".equals(safe.getJSONObject(2).getString("type")),"Cross-skill actions survive one malformed sibling");
        JSONObject moved=safe.getJSONObject(0).getJSONObject("params");
        check(moved.getString("start").equals("2026-12-03T14:00")&&moved.getString("end").equals("2026-12-03T14:30")
            &&!moved.has("reason")&&!moved.has("priority")&&!moved.has("location"),"Normalize both timestamp variants and remove auxiliary and blank fields");
        check(safe.getJSONObject(1).getJSONObject("params").getInt("duration")==30,"Quota default duration");
        JSONObject defaultDraft=cleaned.getJSONObject("schedule_draft");
        check(defaultDraft.getInt("priority")==2&&defaultDraft.getInt("duration")==30
            &&defaultDraft.getString("deadline").equals("2026-12-03T15:00"),"Draft defaults and normalized deadline");
        check(!cleaned.has("schedule_updates")&&cleaned.getString("reply").startsWith(modelReply.getString("reply"))
            &&cleaned.getString("reply").contains("已略过"),"Retain valid update and original text, with a visible degradation note");
        JSONObject report=new JSONObject().put("task_id","todo23").put("start","2026-12-03T14:00").put("end","2026-12-03T15:10");
        JSONObject tail=new JSONObject(report.toString()).put("start","2026-12-03T15:30").put("end","2026-12-03T16:20");
        JSONObject incomplete=new JSONObject().put("task_id","todo21").put("start","2026-12-03T16:20");
        JSONObject third=new JSONObject().put("task_id","todo22").put("start","2026-12-03T16:25").put("end","2026-12-03T17:00");
        JSONObject batch=new JSONObject().put("type","reschedule").put("summary","分段排程")
            .put("params",new JSONObject().put("items",new JSONArray().put(report).put(incomplete).put(tail)));
        JSONObject combined=chatReply(base,model,colloquial,new JSONObject().put("reply","请确认新时间")
            .put("actions",new JSONArray().put(batch)).put("schedule_updates",new JSONArray().put(third)).toString());
        JSONArray scheduled=combined.getJSONArray("actions");
        check(scheduled.length()==3&&!combined.has("schedule_updates"),"Mixed legacy and batch output creates three independent actions");
        check(scheduled.getJSONObject(0).getString("type").equals("update_task")&&scheduled.getJSONObject(0).getJSONObject("params").getInt("duration")==70,
            "First segment shortens original estimate to 70 minutes");
        check(scheduled.getJSONObject(1).getString("type").equals("create_task")&&scheduled.getJSONObject(1).getJSONObject("params").getInt("duration")==50,
            "Second disjoint segment is a 50-minute continuation");
        check(!scheduled.getJSONObject(0).getJSONObject("params").has("water_friendly")
            &&!scheduled.getJSONObject(1).getJSONObject("params").has("water_friendly"),
            "Absent flags survive initial and continuation normalization, even when the stored task is not water friendly");
        check(scheduled.getJSONObject(2).getJSONObject("params").getString("task_id").equals("todo22")
            &&combined.getString("reply").contains("已略过 1 项：缺少结束时间"),"Independent legacy update survives; missing end gets specific reason");
        JSONObject badDraft=chatReply(base,model,chat,"说明 "+new JSONObject().put("reply","可先写作业").put("schedule_draft",42)+" 结束");
        check(!badDraft.has("schedule_draft")&&badDraft.getString("operation_issue").contains("日程草稿格式"),"Invalid draft gets an explicit reason");
        JSONObject reply=new JSONObject().put("reply","可以确认").put("schedule_draft",new JSONObject()
            .put("title","打印").put("duration",10).put("priority",2).put("deadline","2026-12-02T20:15")
            .put("starter_2min","打开打印稿").put("outdoor",false).put("needs_travel",true).put("place_type","study")).put("duplicate_check",match);
        check(new BailianHttp(url->new Fake(200,envelope(reply.toString(),"stop"))).call(base,model,KEY,intake,false)
            .getJSONObject("proposal").getJSONObject("duplicate_check").getInt("suggested_extra_min")==10,"Semantic match is parsed");
        JSONObject draft=new BailianHttp(url->new Fake(200,envelope(reply.toString(),"stop")))
            .call(base,model,KEY,intake,false).getJSONObject("proposal").getJSONObject("schedule_draft");
        check(draft.getString("deadline").equals("2026-12-02T20:15")&&draft.getString("starter_2min").equals("打开打印稿")
            &&draft.getBoolean("needs_travel")&&draft.getString("place_type").equals("study"),"Chat task metadata");
        match.put("matched_task_id","unsent");
        check(!new BailianHttp(url->new Fake(200,envelope(reply.toString(),"stop"))).call(base,model,KEY,intake,false)
            .getJSONObject("proposal").has("duplicate_check"),"Reject unmatched IDs without discarding a valid draft");
        JSONObject imageRequest=new JSONObject().put("action","universal_image")
            .put("image_data_url","data:image/jpeg;base64,/9j/2Q==");
        JSONObject course=new JSONObject().put("title","物理实验").put("kind","fixed").put("start","2026-12-01T14:00")
            .put("end","2026-12-01T15:00").put("duration",60).put("topic_tag","物理实验").put("role","core");
        JSONObject assignment=new JSONObject().put("title","提交作业").put("kind","flex")
            .put("deadline","2026-12-03T21:00").put("duration",30);
        JSONObject imageResult=new JSONObject().put("entries",new JSONArray().put(course).put(assignment));
        String imageResponse=new JSONObject().put("entries",imageResult.getJSONArray("entries")).toString();
        JSONObject got=new BailianHttp(url->new Fake(200,envelope(imageResponse,"stop"))).call(base,model,KEY,imageRequest,false).getJSONObject("proposal");
        check(got.getJSONArray("entries").length()==2&&!got.has("chains"),"Universal images preserve selected source entries without splitting");
    }
}
