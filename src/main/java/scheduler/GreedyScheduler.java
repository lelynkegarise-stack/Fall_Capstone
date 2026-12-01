package scheduler;

import java.util.*;

/**
 * Naive baseline: take exams in input order, put each in the first
 * timeslot/room that works. No ordering heuristic, no room optimisation.
 */
public class GreedyScheduler {

    public static ScheduleResult solve(CSVDataLoader.ScheduleData d, List<int[]> groups, String datasetName) {
        long t0 = System.nanoTime();
        int E = d.exams.length, T = d.timeslots.length, R = d.rooms.length;

        int[][] adj = ConflictGroups.adjacency(groups, E);
        int[] slotOf = new int[E], roomOf = new int[E];
        Arrays.fill(slotOf, -1);
        Arrays.fill(roomOf, -1);

        boolean[][] roomBusy = new boolean[T][R];

        for (int e = 0; e < E; e++) {
            boolean placed = false;
            for (int t = 0; t < T && !placed; t++) {
                // conflict check: any neighbour already in this slot?
                boolean clash = false;
                for (int nb : adj[e]) {
                    if (slotOf[nb] == t) { clash = true; break; }
                }
                if (clash) continue;

                // first room that is free and big enough
                for (int r = 0; r < R; r++) {
                    if (!roomBusy[t][r] && d.roomCapacities[r] >= d.examStudents[e]) {
                        slotOf[e] = t;
                        roomOf[e] = r;
                        roomBusy[t][r] = true;
                        placed = true;
                        break;
                    }
                }
            }
        }

        ScheduleResult res = new ScheduleResult();
        res.dataset = datasetName;
        res.method = "GREEDY";
        res.exams = E; res.timeslots = T; res.rooms = R;
        res.slotOf = slotOf; res.roomOf = roomOf;
        res.computeMetrics(d);
        res.status = res.scheduled == E ? "GREEDY_COMPLETE" : "GREEDY_PARTIAL";
        res.runtimeMs = (System.nanoTime() - t0) / 1e6;
        return res;
    }
}