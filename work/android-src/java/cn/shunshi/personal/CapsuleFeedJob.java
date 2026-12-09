package cn.shunshi.personal;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

public final class CapsuleFeedJob extends JobService {
    private static final int JOB_ID = 320;
    private static final AtomicBoolean FETCHING = new AtomicBoolean();
    private Thread worker;
    private BailianHttp client;

    static void schedule(Context context) {
        try {
            JSONObject state=new JSONObject(Store.load(context));
            JobScheduler jobs=context.getSystemService(JobScheduler.class);
            if(state.getJSONObject("capsules").isNull("auto_window")) {jobs.cancel(JOB_ID);return;}
            if(jobs.getPendingJob(JOB_ID)==null)
                jobs.schedule(new JobInfo.Builder(JOB_ID,new ComponentName(context,CapsuleFeedJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60_000L).setPersisted(true).build());
        }catch(Exception unavailable){/* Manual RSS collection remains available. */}
    }

    static boolean acquire(){return FETCHING.compareAndSet(false,true);}
    static void release(){FETCHING.set(false);}

    @Override public synchronized boolean onStartJob(JobParameters params) {
        try {
            long session=Store.session();
            if(Store.inDemo(this))return false;
            JSONObject state=new JSONObject(Store.load(this));
            ZoneId zone=ZoneId.systemDefault();
            String day=RssFeeds.windowDay(state,System.currentTimeMillis(),zone);
            if(day.isEmpty()||day.equals(Store.prefs(this).getString("capsuleFeedAttempt",""))
                ||!AiCredentials.configured(this,AiCredentials.active(this))||!acquire())return false;
            Store.prefs(this).edit().putString("capsuleFeedAttempt",day).apply();
            BailianHttp call=new BailianHttp();
            client=call;
            worker=new Thread(()->{
                DiagnosticLog.Trace trace=DiagnosticLog.forProfile(this,"capsule");
                JSONObject parsed=null;
                Exception problem=null;
                try {
                    JSONObject savedCapsules=state.getJSONObject("capsules");
                    JSONArray topics=savedCapsules.getJSONArray("topics");
                    JSONObject payload=new JSONObject().put("action","capsule").put("topics",topics)
                        .put("source",RssFeeds.latest(savedCapsules.optJSONArray("rss_sources"),topics));
                    AiCredentials.Connection config=AiCredentials.connection(this);
                    JSONObject result=call.call(config.base,config.model,config.key,payload,false,config.options,trace);
                    parsed=result;
                    if(!Thread.currentThread().isInterrupted())Store.updateSession(this,session,current->
                        RssFeeds.replaceCapsules(current.getJSONObject("capsules"),result.getJSONObject("proposal").getJSONArray("cards")));
                }catch(Exception unavailable){problem=unavailable;/* Existing cards stay intact. */}
                finally{
                    release();
                    DiagnosticLog.record(this,trace,parsed,problem);
                    synchronized(this){
                        if(client==call){client=null;worker=null;jobFinished(params,false);}
                    }
                }
            },"shunshi-rss");
            worker.start();
            return true;
        }catch(Exception unavailable){return false;}
    }

    @Override public synchronized boolean onStopJob(JobParameters params) {
        if(worker!=null)worker.interrupt();
        if(client!=null)client.cancel();
        worker=null;
        client=null;
        return false;
    }
}
