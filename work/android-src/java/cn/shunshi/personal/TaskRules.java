package cn.shunshi.personal;

import java.util.List;
import java.util.HashSet;
import java.util.Set;

/** Shared native selection rules, with no Android dependency. */
public final class TaskRules {
    public static final long MINUTE = 60000L;
    public static final class Task {
        public String id, title, note, location, starter, chainId, chainState, kind;
        public long start, end, explicitReminderAt, deadline;
        public int duration, priority, chainStep, commuteMinutes;
        public boolean done, cancelled, continued;
        public boolean critical, water, quota;
        public long end() { return end > start ? end : start + duration * MINUTE; }
        public boolean locked() { return "locked".equals(chainState); }
        public boolean checkoutDue(long now) {
            return "flex".equals(kind) && !done && !cancelled && !locked() && ended(start,end(),now);
        }
        public String displayTitle() {return critical ? "🔥 紧急 · " + title : title;}
        public boolean active(long now) { return !done && !cancelled && !locked() && start > 0 && start <= now && end() > now; }
        public String details() {
            String place = location == null ? "" : location.trim();
            String launch = starter == null ? "" : starter.trim();
            String extra = launch.isEmpty() ? (note == null ? "" : note.trim()) : "🔥 2分钟启动 · " + launch;
            return place.isEmpty() || extra.isEmpty() ? place + extra : place + " · " + extra;
        }
        public String reminderKey() { return id + ":" + start; }
        public long remindAt() {
            long departure=start-(Math.max(0,commuteMinutes)+5L)*MINUTE;
            return explicitReminderAt>0?Math.min(explicitReminderAt,departure):departure;
        }
    }
    static boolean ended(long start,long end,long now) {return start>0&&end<=now;}
    public static Task next(List<Task> tasks, long now) {
        Task best = null, activeFlex = null;
        for (Task task : tasks) {
            if (task.done || task.cancelled || task.locked() || task.start <= 0 || task.end() <= now) continue;
            if ("flex".equals(task.kind) && task.active(now) && earlier(task, activeFlex)) activeFlex = task;
            if (best == null || task.active(now) && !best.active(now)
                || task.active(now) == best.active(now) && earlier(task,best)) best = task;
        }
        return waterCourse(tasks,activeFlex,now)!=null?activeFlex:best;
    }
    private static boolean earlier(Task task,Task other) {
        return other==null || task.start<other.start || task.start==other.start && task.priority>other.priority;
    }
    static Task waterCourse(List<Task> tasks,Task current,long now) {
        if(current==null||!"flex".equals(current.kind)||!current.active(now))return null;
        Task course=null;
        for(Task task:tasks)if("fixed".equals(task.kind)&&task.water&&task.active(now)&&earlier(task,course))course=task;
        return course;
    }
    public static final class Widget {
        public String mode,status,title,meta,hint,footer,button,completeId,weather;
        public boolean urgent;
        public long bookingStart;
        public int progress=-1;
    }
    private static String clock(long millis){
        return new java.text.SimpleDateFormat("HH:mm",java.util.Locale.CHINA).format(new java.util.Date(millis));
    }
    private static String where(Task task){
        return clock(task.start)+"–"+clock(task.end())+(task.location==null||task.location.isEmpty()?"":" · "+task.location);
    }
    public static Widget widget(List<Task> tasks,long now,String weather){
        Widget m=new Widget();
        Task main=next(tasks,now),water=waterCourse(tasks,main,now),due=null,following=null;
        int count=0;
        for(Task task:tasks){
            if(task.done||task.cancelled||task.locked())continue;
            if("flex".equals(task.kind))count++;
            if(task.checkoutDue(now)&&(due==null||task.end()<due.end()))due=task;
        }
        if(water==null&&due!=null)main=due;
        for(Task task:tasks)if(task!=main&&!task.done&&!task.cancelled&&!task.locked()&&task.start>now&&earlier(task,following))following=task;
        m.footer=(following==null?"":"下接 "+clock(following.start)+" "+following.title+" · ")+"待办 "+count+" 项";
        m.weather=weather;
        boolean checkout=main!=null&&main==due, active=main!=null&&main.active(now);
        m.mode=water!=null?"water":checkout?"due":main==null?"idle":"normal";
        m.title=main==null?"此刻留白，好好歇一会儿":main.title;
        m.meta=main==null?"接下来不用赶，放松一下":where(main);
        m.urgent=main!=null&&main.critical&&"normal".equals(m.mode);
        String remain=active?" · 剩"+((main.end()-now+MINUTE-1)/MINUTE)+"分":"";
        m.status=water!=null?"🍃 水课同步"+remain:checkout?"⏰ 待结账":main==null?"空闲":active?"进行中"+remain:"下一项";
        if(active)m.progress=(int)Math.min(100,100.0*(now-main.start)/(main.end()-main.start));
        m.hint=water!=null?"📚 当前水课："+water.title+" · "+where(water):checkout?"已到点，选择四种结账方式之一":
            main==null?(count>0?"还有待办可安排到空档":"今日暂无待办，安心休息"):
            "✨ "+(main.starter==null||main.starter.trim().isEmpty()?"先花 2 分钟准备下一步":main.starter);
        if(main!=null&&!checkout&&"flex".equals(main.kind)&&(!main.quota||active))m.completeId=main.id;
        m.bookingStart=main==null?0:main.start;
        m.button=checkout?"去结账":m.completeId!=null?"完成":"打开顺时";
        return m;
    }
    public static boolean reminderDue(Task task, long now) {
        return !task.done && !task.cancelled && !task.locked() && task.start > 0 && now >= task.remindAt() && now < task.start;
    }
    public static boolean updateChains(List<Task> tasks, long now) {
        Set<String> released = new HashSet<>(), waiting = new HashSet<>();
        boolean changed = false;
        for (Task task : tasks) {
            if (task.chainId == null || task.chainId.isEmpty()) continue;
            if (task.done && !"done".equals(task.chainState)) {
                task.chainState = "done";
                changed = true;
            }
            if (task.chainStep != 2 || task.cancelled || task.continued) continue;
            if (task.done || !"flex".equals(task.kind) && task.start > 0 && task.end() <= now) released.add(task.chainId);
            else waiting.add(task.chainId);
        }
        released.removeAll(waiting);
        for (Task task : tasks) {
            if (task.chainStep == 3 && task.locked() && released.contains(task.chainId)) {
                task.chainState = "ready";
                changed = true;
            }
        }
        return changed;
    }
    private TaskRules() {}
}
