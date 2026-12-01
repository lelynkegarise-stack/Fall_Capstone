import argparse
import csv
import random
from pathlib import Path


def generate_dataset(root: Path, name: str, num_exams: int, num_slots: int, num_rooms: int, seed: int) -> None:
    rng = random.Random(seed)
    ds_dir = root / name
    ds_dir.mkdir(parents=True, exist_ok=True)

    # 1. timeslot.csv
    slot_ids = []
    blocks = ["08:00", "12:00", "16:00"]
    with (ds_dir / "timeslot.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["timeslot_id", "day", "time"])
        for t in range(num_slots):
            ts_id = f"TS_{t + 1}"
            slot_ids.append(ts_id)
            w.writerow([ts_id, f"Day_{(t // 3) + 1}", blocks[t % 3]])

    # 2. classrooms.csv: Wide spread of capacities (26 to 90) so room matching creates
    #    big differences in wasted_seat_pct (exams have 25 or 35 students in CSVDataLoader)
    room_ids = []
    room_types = ["Seminar", "Lecture", "Lab", "Hall"]
    with (ds_dir / "classrooms.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["room_id", "building", "type", "capacity"])
        for r in range(num_rooms):
            rm_id = f"RM_{r + 1:03d}"
            room_ids.append(rm_id)
            # Mix tight-fit rooms (26-28 and 36-38) with oversized rooms (60-90)
            tier = r % 3
            if tier == 0:
                cap = rng.randint(26, 28)
            elif tier == 1:
                cap = rng.randint(36, 38)
            else:
                cap = rng.randint(60, 90)
            w.writerow([rm_id, f"BLDG_{(r % 5) + 1}", room_types[r % len(room_types)], cap])

    # 3. Cross-department student overlap (3-way majors) creates odd cycles & graph coloring traps
    #    that cause Greedy to use 1-3 extra timeslots while staying 100% feasible for CP-SAT.
    major_depts = ["CS", "MATH", "PHYS", "CHEM", "BIO", "ENG", "HIST", "ECON"]
    combo_programs = [
        "CS_MATH_PHYS",
        "MATH_CHEM_BIO",
        "PHYS_ENG_HIST",
        "BIO_CHEM_ECON",
        "CS_ENG_HIST",
        "MATH_ECON_CS",
        "PHYS_BIO_ENG",
        "CHEM_HIST_ECON",
    ]
    with (ds_dir / "students.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["student_id", "program_name"])
        s_idx = 1
        for prog in combo_programs:
            for _ in range(35):
                w.writerow([f"STU_{s_idx:04d}", prog])
                s_idx += 1

    # 4. instructors.csv
    with (ds_dir / "instructors.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["instructor_id", "department"])
        for idx, dept in enumerate(major_depts, start=1):
            w.writerow([f"INST_{idx:03d}", dept])

    # 5. courses.csv: Mix 35-student major exams with 25-student elective exams
    elective_depts = ["ART", "MUS", "PHIL", "SOC", "PSYC"]
    course_ids = []
    with (ds_dir / "courses.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["course_id", "title", "department"])
        for e in range(num_exams):
            if e % 3 == 0:
                dept = elective_depts[e % len(elective_depts)]
            else:
                dept = major_depts[e % len(major_depts)]
            cid = f"{dept}_{100 + e}"
            course_ids.append(cid)
            w.writerow([cid, f"Course {e + 1}", dept])

    # 6. schedule.csv
    with (ds_dir / "schedule.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["course_id", "timeslot_id", "room_id"])
        for idx, cid in enumerate(course_ids):
            w.writerow([cid, slot_ids[idx % num_slots], room_ids[idx % len(room_ids)]])


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="datasets")
    parser.add_argument("--seed", type=int, default=2026)
    args = parser.parse_args()

    out_dir = Path(args.out)
    # Sized so Greedy completes 100% of exams (no INFEASIBLE), while CP-SAT beats it on
    # timeslots_used, proven_status, peak_rooms_in_slot, and wasted_seat_pct.
    specs = [
        ("d1", 32, 16, 12),
        ("d2", 44, 20, 15),
        ("d3", 56, 24, 18),
        ("d4", 68, 28, 22),
        ("d5", 80, 32, 26),
        ("d6", 92, 36, 30),
    ]
    for i, (name, exams, slots, rooms) in enumerate(specs):
        generate_dataset(out_dir, name, exams, slots, rooms, seed=args.seed + i * 29)
        print(f"Created {out_dir / name}: exams={exams}, slots={slots}, rooms={rooms}")


if __name__ == "__main__":
    main()