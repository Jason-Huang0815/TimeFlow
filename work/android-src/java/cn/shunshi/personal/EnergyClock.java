package cn.shunshi.personal;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.json.JSONObject;

final class EnergyClock {
    private static final long MIN = LocalMlEngine.MIN;
    private static final int WAKE = 450;

    static boolean refresh(JSONObject state, long now, ZoneId zone) throws Exception {
        JSONObject meta = state.getJSONObject("meta");
        int minute=LocalMlEngine.minute(now,zone);
        int ceiling=minute<450?3:minute<1140?10:Math.max(3,10-(minute-1140)/35);
        int original=meta.getInt("energy");
        if(original>ceiling)meta.put("energy",ceiling);
        long previous = meta.optLong("energy_at");
        if (previous == 0 || now < previous) {
            meta.put("energy_at", now).put("energy_idle_ms", 0);
            return true;
        }
        if (now - previous < MIN) return original>ceiling;
        LocalDate today = TaskIntelligence.day(now, zone);
        long wake = TaskIntelligence.at(today, WAKE, zone);
        if (wake > now) wake = TaskIntelligence.at(today.minusDays(1), WAKE, zone);
        int energy = meta.getInt("energy");
        long idle = meta.optLong("energy_idle_ms");
        if (previous < wake) {
            previous = wake;
            double anchor = state.getJSONObject("ml_state").getJSONObject("energy_curve").optDouble("3", 8);
            energy = (int) Math.round(LocalMlEngine.clip(anchor, 1, 10));
            idle = 0;
        }
        List<long[]> occupied = new ArrayList<>();
        TreeSet<Long> boundaries = new TreeSet<>();
        List<Long> courseEnds = new ArrayList<>();
        boundaries.add(now);
        long napStart = meta.optLong("energy_nap_start"), napEnd = meta.optLong("energy_nap_end");
        for (JSONObject task : TaskIntelligence.tasks(state)) {
            long start = task.optLong("start"), end = TaskIntelligence.end(task);
            if (task.optBoolean("cancelled") || "locked".equals(task.optString("chain_state"))) continue;
            long started=task.optLong("started_at");
            if(started>0)block(occupied,boundaries,started,task.optBoolean("done")?task.optLong("completedAt",end):now,previous,now);
            if (start <= 0 || end <= start) continue;
            boolean hard = "fixed".equals(task.optString("kind")) && "hard".equals(task.optString("focus_level"));
            long finished = task.optLong("completedAt", end);
            if (hard && finished >= end && end > previous && end <= now) {
                boundaries.add(end);
                courseEnds.add(end);
            }
            if (task.optBoolean("done")) end = Math.min(end, finished);
            block(occupied, boundaries, start, end, previous, now);
        }
        LocalDate date = TaskIntelligence.day(previous, zone);
        block(occupied, boundaries, TaskIntelligence.at(date, 1380, zone),
            TaskIntelligence.at(date.plusDays(1), WAKE, zone), previous, now);
        int napMinutes = (int)((napEnd - napStart) / MIN);
        long rewardAt = napMinutes >= 90 ? napStart + 90*MIN : napMinutes >= 20 ? napStart + 20*MIN : 0;
        if (rewardAt > previous && napStart < now) {
            boolean interrupted = meta.optBoolean("energy_nap_interrupted");
            for (long[] span : occupied) if (span[0] < rewardAt && span[1] > napStart) interrupted = true;
            if (interrupted) {
                meta.put("energy_nap_interrupted", true);
                rewardAt = 0;
            } else if (rewardAt <= now) boundaries.add(rewardAt);
        }
        block(occupied, boundaries, napStart, napEnd, previous, now);
        long cursor = previous;
        for (long boundary : boundaries) {
            boolean busy = false;
            for (long[] span : occupied) if (span[0] <= cursor && cursor < span[1]) { busy = true; break; }
            if (busy) idle = 0;
            else {
                idle += boundary - cursor;
                energy = Math.min(10, energy + (int)(idle / (45*MIN)));
                idle %= 45*MIN;
            }
            if (boundary == rewardAt) energy = Math.min(10, energy + (napMinutes >= 90 ? 2 : 1));
            for (long end : courseEnds) if (end == boundary) energy = Math.max(1, energy - 1);
            cursor = boundary;
        }
        meta.put("energy", Math.min(ceiling,energy)).put("energy_at", now).put("energy_idle_ms", idle);
        if (napEnd > 0 && napEnd <= now) {
            meta.remove("energy_nap_start");
            meta.remove("energy_nap_end");
            meta.remove("energy_nap_interrupted");
        }
        return true;
    }

    private static void block(List<long[]> spans, TreeSet<Long> marks, long start, long end, long from, long now) {
        if (start >= now || end <= from || end <= start) return;
        spans.add(new long[]{start, end});
        if (start > from) marks.add(start);
        if (end <= now) marks.add(end);
    }

    private EnergyClock() {}
}
