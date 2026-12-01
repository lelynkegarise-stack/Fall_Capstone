package scheduler;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.ortools.Loader;

/**
 * Runs greedy + CP-SAT on every sub-folder of a datasets root.
 * Writes results.csv (original format, used for resume) and comparison.csv (8 variables).
 *
 * Usage: java scheduler.BatchSchedulerRunner [datasetsRoot] [timeLimitSec] [includeStudents] [resume]
 */
public class BatchSchedulerRunner {

    private static final String OUTPUT_FILE = "results.csv";
    private static final String COMPARE_FILE = "comparison.csv";

    // Order matters: first 4 are where CP-SAT should win, last 4 are "doesn't matter / greedy wins"
    private static final String[] VARS = {
        "1_exams_scheduled",
        "2_enrollments_unscheduled",
        "3_timeslots_used",
        "4_proven_status",
        "5_runtime_ms",
        "6_hard_violations",
        "7_peak_rooms_in_slot",
        "8_wasted_seat_pct"
    };

    /** Everything we measure for one method on one dataset. */
    static class M {
        int scheduled;
        long enrollUnscheduled;
        int slotsUsed;
        boolean complete;
        boolean proven;          // OPTIMAL or INFEASIBLE
        double runtimeMs;
        int violations;
        int peakRooms;
        double wastedPct;
    }

    public static void main(String[] args) throws IOException {
        String root = args.length > 0 ? args[0] : "datasets";
        double timeLimit = args.length > 1 ? Double.parseDouble(args[1]) : 500.0;
        boolean includeStudents = args.length > 2 ? Boolean.parseBoolean(args[2]) : true;
        boolean resume = args.length > 3 ? Boolean.parseBoolean(args[3]) : true;
        int workers = Runtime.getRuntime().availableProcessors();

        File rootDir = new File(root);
        File[] dirs = rootDir.listFiles(File::isDirectory);
        if (dirs == null || dirs.length == 0) {
            System.err.println("No dataset folders found in root directory: " + rootDir.getAbsolutePath());
            return;
        }
        Arrays.sort(dirs, Comparator.comparing(File::getName, BatchSchedulerRunner::naturalCompare));

        System.out.println("Root directory: " + rootDir.getAbsolutePath());
        System.out.println("Discovered " + dirs.length + " dataset folders:");
        for (int i = 0; i < dirs.length; i++) System.out.println("  [" + (i + 1) + "] " + dirs[i].getName());
        System.out.flush();

        Set<String> completedDatasets = new HashSet<>();
        File outFile = new File(OUTPUT_FILE);
        File cmpFile = new File(COMPARE_FILE);
        boolean append = false;

        if (resume && outFile.exists() && outFile.length() > 0) {
            completedDatasets = loadCompletedDatasets(outFile);
            append = true;
            System.out.println("Resuming (" + completedDatasets.size() + " datasets already recorded).");
        }
        boolean cmpAppend = append && cmpFile.exists() && cmpFile.length() > 0;

        System.out.println("\nLoading Google OR-Tools native libraries...");
        Loader.loadNativeLibraries();

        // JIT warmup
        File warmupTarget = dirs[0];
        for (File d : dirs) {
            if (!completedDatasets.contains(d.getName())) { warmupTarget = d; break; }
        }
        System.out.println("Running JIT warmup on " + warmupTarget.getName() + "...");
        try {
            CSVDataLoader.ScheduleData warm = new CSVDataLoader(warmupTarget.getPath()).loadAllDatasets();
            GreedyScheduler.solve(warm, ConflictGroups.build(warm, includeStudents), "warmup");
        } catch (Exception e) {
            System.err.println("Warning: JIT warmup failed: " + e.getMessage());
        }

        // tally[var] = {cpWins, greedyWins, ties}
        Map<String, int[]> tally = new LinkedHashMap<>();
        for (String v : VARS) tally.put(v, new int[3]);

        int succeeded = 0, failed = 0, skipped = 0;

        try (PrintWriter out = new PrintWriter(new FileWriter(outFile, append));
             PrintWriter cmp = new PrintWriter(new FileWriter(cmpFile, cmpAppend))) {

            if (!append) { out.println(ScheduleResult.csvHeader()); out.flush(); }
            if (!cmpAppend) {
                cmp.println("dataset,method,status,exams_scheduled,enrollments_unscheduled,timeslots_used,"
                        + "proven_status,runtime_ms,hard_violations,peak_rooms_in_slot,wasted_seat_pct");
                cmp.flush();
            }

            for (int i = 0; i < dirs.length; i++) {
                File dir = dirs[i];
                String name = dir.getName();

                if (resume && completedDatasets.contains(name)) {
                    System.out.println("\nSkipping [" + name + "] — already in " + OUTPUT_FILE);
                    skipped++;
                    continue;
                }

                System.out.println("\n----------------------------------------");
                System.out.println("Processing dataset [" + name + "] (" + (i + 1) + " of " + dirs.length + ")");
                System.out.println("----------------------------------------");

                try {
                    CSVDataLoader.ScheduleData data = new CSVDataLoader(dir.getPath()).loadAllDatasets();
                    List<int[]> groups = ConflictGroups.build(data, includeStudents);

                    System.out.println("-> Running Greedy Scheduler...");
                    ScheduleResult greedy = GreedyScheduler.solve(data, groups, name);

                    System.out.println("-> Running CP-SAT (limit " + timeLimit + "s, workers " + workers + ")...");
                    ScheduleResult cp = SchedulingSolver.solve(data, groups, name, timeLimit, workers, greedy);

                    greedy.computeExtras(data, groups);
                    cp.computeExtras(data, groups);

                    M g = measure(data, groups, greedy);
                    M c = measure(data, groups, cp);

                    printComparison(name, g, c, tally);

                    out.println(greedy.toCsvRow());
                    out.println(cp.toCsvRow());
                    out.flush();
                    cmp.println(cmpRow(name, "GREEDY", greedy.status, g));
                    cmp.println(cmpRow(name, "CP-SAT", cp.status, c));
                    cmp.flush();
                    succeeded++;
                } catch (Exception | AssertionError ex) {
                    failed++;
                    System.err.println("ERROR processing dataset [" + name + "]: "
                            + ex.getClass().getSimpleName() + " - " + ex.getMessage());
                    ex.printStackTrace();
                }
            }
        }

        System.out.println("\n========================================");
        System.out.println("Batch finished! Succeeded: " + succeeded + ", Failed: " + failed + ", Skipped: " + skipped);
        System.out.println("\nTally across datasets run this session (CP-SAT wins / greedy wins / ties):");
        for (Map.Entry<String, int[]> en : tally.entrySet()) {
            int[] t = en.getValue();
            System.out.printf("  %-28s %3d / %3d / %3d%n", en.getKey(), t[0], t[1], t[2]);
        }
        System.out.println("Results: " + outFile.getAbsolutePath());
        System.out.println("Comparison: " + cmpFile.getAbsolutePath());
        System.out.println("========================================");
    }

    // ------------------------------------------------------------------
    // Measuring the 8 variables
    // ------------------------------------------------------------------
    private static M measure(CSVDataLoader.ScheduleData d, List<int[]> groups, ScheduleResult r) {
        int E = d.exams.length, T = d.timeslots.length, R = d.rooms.length;
        M m = new M();
        int[] roomsInSlot = new int[Math.max(T, 1)];
        Set<Long> roomSlotTaken = new HashSet<>();
        long capSum = 0, usedSeats = 0;

        for (int e = 0; e < E; e++) {
            int t = r.slotOf[e], rm = r.roomOf[e];
            if (t < 0 || rm < 0) {
                m.enrollUnscheduled += d.examStudents[e];
                continue;
            }
            m.scheduled++;
            m.slotsUsed = Math.max(m.slotsUsed, t + 1);
            roomsInSlot[t]++;
            capSum += d.roomCapacities[rm];
            usedSeats += d.examStudents[e];
            if (d.roomCapacities[rm] < d.examStudents[e]) m.violations++;            // capacity
            if (!roomSlotTaken.add((long) t * R + rm)) m.violations++;               // room double-booked
        }
        for (int[] g : groups) {                                                      // student/instructor clash
            Set<Integer> seen = new HashSet<>();
            for (int e : g) {
                int t = r.slotOf[e];
                if (t >= 0 && !seen.add(t)) m.violations++;
            }
        }
        for (int c : roomsInSlot) m.peakRooms = Math.max(m.peakRooms, c);
        m.wastedPct = capSum == 0 ? 0 : 100.0 * (capSum - usedSeats) / capSum;
        m.complete = m.scheduled == E;
        m.proven = "OPTIMAL".equals(r.status) || "INFEASIBLE".equals(r.status);
        m.runtimeMs = r.runtimeMs;
        return m;
    }

    // ------------------------------------------------------------------
    // Comparison + output
    // ------------------------------------------------------------------
    /** Returns "CP", "GREEDY" or "TIE". lowerBetter flips direction. */
    private static String winner(double g, double c, boolean lowerBetter) {
        if (Math.abs(g - c) < 1e-9) return "TIE";
        boolean cpBetter = lowerBetter ? c < g : c > g;
        return cpBetter ? "CP" : "GREEDY";
    }

    private static void printComparison(String name, M g, M c, Map<String, int[]> tally) {
        String[] w = new String[8];
        w[0] = winner(g.scheduled, c.scheduled, false);
        w[1] = winner(g.enrollUnscheduled, c.enrollUnscheduled, true);
        // slots only meaningful if both complete; otherwise a partial schedule "uses" fewer slots unfairly
        w[2] = (g.complete && c.complete) ? winner(g.slotsUsed, c.slotsUsed, true) : "N/A";
        w[3] = winner(g.proven ? 1 : 0, c.proven ? 1 : 0, false);
        w[4] = winner(g.runtimeMs, c.runtimeMs, true);
        w[5] = winner(g.violations, c.violations, true);
        w[6] = winner(g.peakRooms, c.peakRooms, true);
        w[7] = winner(g.wastedPct, c.wastedPct, true);

        String[] gv = {
            "" + g.scheduled, "" + g.enrollUnscheduled, g.complete ? "" + g.slotsUsed : "-",
            g.proven ? "yes" : "no", String.format("%.1f", g.runtimeMs), "" + g.violations,
            "" + g.peakRooms, String.format("%.1f", g.wastedPct) };
        String[] cv = {
            "" + c.scheduled, "" + c.enrollUnscheduled, c.complete ? "" + c.slotsUsed : "-",
            c.proven ? "yes" : "no", String.format("%.1f", c.runtimeMs), "" + c.violations,
            "" + c.peakRooms, String.format("%.1f", c.wastedPct) };

        System.out.println("\n  Comparison for [" + name + "]");
        System.out.printf("  %-28s %12s %12s   %s%n", "variable", "greedy", "cp-sat", "winner");
        for (int i = 0; i < VARS.length; i++) {
            System.out.printf("  %-28s %12s %12s   %s%n", VARS[i], gv[i], cv[i], w[i]);
            int[] t = tally.get(VARS[i]);
            if (w[i].equals("CP")) t[0]++;
            else if (w[i].equals("GREEDY")) t[1]++;
            else if (w[i].equals("TIE")) t[2]++;
        }
        System.out.flush();
    }

    private static String cmpRow(String name, String method, String status, M m) {
        return String.join(",", name, method, status,
                "" + m.scheduled, "" + m.enrollUnscheduled, m.complete ? "" + m.slotsUsed : "",
                "" + m.proven, String.format("%.1f", m.runtimeMs), "" + m.violations,
                "" + m.peakRooms, String.format("%.2f", m.wastedPct));
    }

    // ------------------------------------------------------------------
    // Helpers (unchanged)
    // ------------------------------------------------------------------
    private static Set<String> loadCompletedDatasets(File csvFile) {
        Set<String> done = new HashSet<>();
        try (BufferedReader br = new BufferedReader(new FileReader(csvFile))) {
            String line;
            boolean isHeader = true;
            while ((line = br.readLine()) != null) {
                if (isHeader) { isHeader = false; continue; }
                if (line.trim().isEmpty()) continue;
                String[] parts = line.split(",", 2);
                if (parts.length > 0 && !parts[0].trim().isEmpty()) done.add(parts[0].trim());
            }
        } catch (IOException e) {
            System.err.println("Warning: Could not read existing " + csvFile.getName() + ": " + e.getMessage());
        }
        return done;
    }

    private static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int sa = i, sb = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                long na = Long.parseLong(a.substring(sa, i)), nb = Long.parseLong(b.substring(sb, j));
                if (na != nb) return Long.compare(na, nb);
            } else {
                if (ca != cb) return Character.compare(ca, cb);
                i++; j++;
            }
        }
        return Integer.compare(a.length(), b.length());
    }
}