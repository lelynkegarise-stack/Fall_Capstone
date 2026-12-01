package scheduler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.google.ortools.sat.BoolVar;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import com.google.ortools.sat.IntVar;
import com.google.ortools.sat.LinearExpr;
import com.google.ortools.sat.LinearExprBuilder;
import com.google.ortools.sat.Literal;

public class SchedulingSolver {

    public static ScheduleResult solve(CSVDataLoader.ScheduleData d, List<int[]> groups,
                                       String datasetName, double timeLimitSec, int workers) {
        return solve(d, groups, datasetName, timeLimitSec, workers, null);
    }

    public static ScheduleResult solve(CSVDataLoader.ScheduleData d, List<int[]> groups,
                                       String datasetName, double timeLimitSec, int workers,
                                       ScheduleResult greedyHint) {
        long t0 = System.nanoTime();
        int E = d.exams.length, T = d.timeslots.length, R = d.rooms.length;

        ScheduleResult res = new ScheduleResult();
        res.dataset = datasetName;
        res.method = "CP-SAT";
        res.exams = E;
        res.timeslots = T;
        res.rooms = R;
        res.slotOf = new int[E];
        res.roomOf = new int[E];
        Arrays.fill(res.slotOf, -1);
        Arrays.fill(res.roomOf, -1);

        // ---- Quick infeasibility: some exam fits in no room ----
        int maxCap = 0;
        for (int r = 0; r < R; r++) {
            maxCap = Math.max(maxCap, d.roomCapacities[r]);
        }
        for (int e = 0; e < E; e++) {
            if (d.examStudents[e] > maxCap) {
                return infeasible(d, res, t0);
            }
        }

        // ---- Lower bound on timeslots ----
        int[] clique = new int[0];
        for (int[] g : groups) {
            if (g.length > clique.length) {
                clique = g;
            }
        }
        int lb = Math.max(1, clique.length);
        int roomLb = (R > 0) ? (int) Math.ceil((double) E / R) : T;
        lb = Math.max(lb, roomLb);

        System.out.println("[CP-SAT Debug] Lower Bound (clique/rooms): " + lb + " | Available Timeslots (T): " + T);
        System.out.flush();

        if (lb > T) {
            System.err.println("[CP-SAT ERROR] Infeasible: Lower bound (" + lb + ") exceeds available timeslots (" + T + ")!");
            System.err.flush();
            return infeasible(d, res, t0);
        }

        // ---- Validate greedy hint up front ----
        boolean hintComplete = false;
        int hintSlots = -1; // max hinted slot + 1
        if (greedyHint != null && greedyHint.slotOf != null && greedyHint.roomOf != null) {
            hintComplete = greedyHint.scheduled == E;
            for (int e = 0; e < E; e++) {
                int hs = greedyHint.slotOf[e];
                int hr = greedyHint.roomOf[e];
                boolean ok = hs >= 0 && hs < T && hr >= 0 && hr < R
                        && d.roomCapacities[hr] >= d.examStudents[e];
                if (ok) {
                    hintSlots = Math.max(hintSlots, hs + 1);
                } else if (hintComplete) {
                    hintComplete = false;
                }
            }
        }

        // ---- Cap timeslots at greedy's solution size when greedy is complete ----
        int Te = T;
        if (hintComplete && hintSlots >= lb) {
            Te = hintSlots;
        }
        System.out.println("[CP-SAT Debug] Model timeslots: " + Te + (Te < T ? " (capped from greedy)" : ""));
        System.out.flush();

        CpModel model = new CpModel();

        BoolVar[][][] x = new BoolVar[E][R][Te];
        BoolVar[][] y = new BoolVar[E][Te];
        BoolVar[] used = new BoolVar[Te];

        for (int t = 0; t < Te; t++) {
            used[t] = model.newBoolVar("used_" + t);
        }

        for (int e = 0; e < E; e++) {
            for (int t = 0; t < Te; t++) {
                y[e][t] = model.newBoolVar("y_" + e + "_" + t);
                model.addImplication(y[e][t], used[t]);
            }
        }

        // 1. Each exam in exactly one (room, timeslot) with sufficient capacity
        for (int e = 0; e < E; e++) {
            List<Literal> examPlacements = new ArrayList<>();
            for (int t = 0; t < Te; t++) {
                List<Literal> roomVarsForSlot = new ArrayList<>();
                for (int r = 0; r < R; r++) {
                    if (d.roomCapacities[r] >= d.examStudents[e]) {
                        x[e][r][t] = model.newBoolVar("x_" + e + "_" + r + "_" + t);
                        roomVarsForSlot.add(x[e][r][t]);
                        examPlacements.add(x[e][r][t]);
                    }
                }
                if (!roomVarsForSlot.isEmpty()) {
                    model.addEquality(LinearExpr.sum(roomVarsForSlot.toArray(new Literal[0])), y[e][t]);
                } else {
                    model.addEquality(y[e][t], 0);
                }
            }
            if (examPlacements.isEmpty()) {
                return infeasible(d, res, t0);
            }
            model.addExactlyOne(examPlacements.toArray(new Literal[0]));
        }

        // 2. Room exclusivity per timeslot
        for (int t = 0; t < Te; t++) {
            for (int r = 0; r < R; r++) {
                List<Literal> examsInRoom = new ArrayList<>();
                for (int e = 0; e < E; e++) {
                    if (x[e][r][t] != null) {
                        examsInRoom.add(x[e][r][t]);
                    }
                }
                if (examsInRoom.size() > 1) {
                    model.addAtMostOne(examsInRoom.toArray(new Literal[0]));
                }
            }
        }

        // 3. Conflict groups cannot share a timeslot
        for (int[] g : groups) {
            if (g.length < 2) continue;
            for (int t = 0; t < Te; t++) {
                Literal[] lits = new Literal[g.length];
                for (int i = 0; i < g.length; i++) {
                    lits[i] = y[g[i]][t];
                }
                model.addAtMostOne(lits);
            }
        }

        // 4. Symmetry breaking: used slots form a prefix; first lb slots always used
        for (int t = 0; t + 1 < Te; t++) {
            model.addImplication(used[t + 1], used[t]);
        }
        for (int t = 0; t < Math.min(lb, Te); t++) {
            model.addEquality(used[t], 1);
        }

        // 5. Warm start from greedy (complete or partial)
        boolean anyHint = false;
        if (greedyHint != null && greedyHint.slotOf != null && greedyHint.roomOf != null) {
            int maxHintSlot = -1;
            for (int e = 0; e < E; e++) {
                int hs = greedyHint.slotOf[e];
                int hr = greedyHint.roomOf[e];
                if (hs < 0 || hs >= Te || hr < 0 || hr >= R || x[e][hr][hs] == null) continue;
                anyHint = true;
                maxHintSlot = Math.max(maxHintSlot, hs);
                for (int t = 0; t < Te; t++) {
                    model.addHint(y[e][t], t == hs ? 1 : 0);
                    for (int r = 0; r < R; r++) {
                        if (x[e][r][t] != null) {
                            model.addHint(x[e][r][t], (t == hs && r == hr) ? 1 : 0);
                        }
                    }
                }
            }
            if (anyHint) {
                for (int t = 0; t < Te; t++) {
                    model.addHint(used[t], t <= maxHintSlot ? 1 : 0);
                }
            }
        }

        // 6. Hierarchical Objective:
        //    (1) Minimize timeslots used (weight 1,000,000)
        //    (2) Minimize peak rooms in any slot (weight 1,000)
        //    (3) Minimize wasted seats across placements (weight 1)
        IntVar peakRooms = model.newIntVar(0, Math.max(0, R), "peak_rooms");
        for (int t = 0; t < Te; t++) {
            List<Literal> activeInSlot = new ArrayList<>();
            for (int e = 0; e < E; e++) {
                activeInSlot.add(y[e][t]);
            }
            if (!activeInSlot.isEmpty()) {
                model.addLessOrEqual(LinearExpr.sum(activeInSlot.toArray(new Literal[0])), peakRooms);
            }
        }

        LinearExprBuilder obj = LinearExpr.newBuilder();
        obj.addWeightedSum(used, createRepeatedArray(Te, 1_000_000L));
        obj.addTerm(peakRooms, 1_000L);

        for (int e = 0; e < E; e++) {
            for (int r = 0; r < R; r++) {
                long waste = (long) d.roomCapacities[r] - d.examStudents[e];
                if (waste <= 0) continue;
                for (int t = 0; t < Te; t++) {
                    if (x[e][r][t] != null) {
                        obj.addTerm(x[e][r][t], waste);
                    }
                }
            }
        }
        model.minimize(obj);

        System.out.println("[CP-SAT Debug] Model built. Hint: "
                + (hintComplete ? "complete" : anyHint ? "partial" : "none") + ". Starting search...");
        System.out.flush();

        CpSolver solver = new CpSolver();
        solver.getParameters().setMaxTimeInSeconds(timeLimitSec);
        solver.getParameters().setNumWorkers(workers);
        solver.getParameters().setLinearizationLevel(1);
        solver.getParameters().setSymmetryLevel(2);
        solver.getParameters().setCpModelProbingLevel(1);
        if (anyHint && !hintComplete) {
            solver.getParameters().setRepairHint(true);
        }

        CpSolverStatus status = solver.solve(model);
        res.status = status.toString();

        System.out.println("[CP-SAT Debug] Solver finished with status: " + res.status);
        System.out.flush();

        if (status == CpSolverStatus.OPTIMAL || status == CpSolverStatus.FEASIBLE) {
            for (int e = 0; e < E; e++) {
                for (int t = 0; t < Te; t++) {
                    for (int r = 0; r < R; r++) {
                        if (x[e][r][t] != null && solver.booleanValue(x[e][r][t])) {
                            res.slotOf[e] = t;
                            res.roomOf[e] = r;
                        }
                    }
                }
            }
        }

        res.computeMetrics(d);
        res.runtimeMs = (System.nanoTime() - t0) / 1e6;
        return res;
    }

    private static ScheduleResult infeasible(CSVDataLoader.ScheduleData d, ScheduleResult res, long t0) {
        res.status = "INFEASIBLE";
        res.computeMetrics(d);
        res.runtimeMs = (System.nanoTime() - t0) / 1e6;
        return res;
    }

    private static long[] createRepeatedArray(int len, long val) {
        long[] arr = new long[len];
        Arrays.fill(arr, val);
        return arr;
    }
}