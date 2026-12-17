"""Run from the fork with Python 3.9+ and JDK 21 on PATH.

First run mvn -pl Mage.Tests -am test -Dtest=MadPriorityTest
-Dsurefire.failIfNoSpecifiedTests=false -DfailIfNoTests=false from the repository
root. Both pinned commits must exist locally (fetch the fork's master and
feature/monte-carlo-ai branches). No network or checkout changes are made here.

python Mage.Tests/benchmarks/mad/mirrors.py
The default series scores 20 games per rival, swapping seats within each pair.
Use --stress for 30 games per rival with the stress decks and a repetition guard.
Supply a custom sequence such as O0 O1 M0 M1 to run a subset.
O = original MAD, M = Monte Carlo. Even numbers put current MAD first.
Tens select red, blue, green or white. M8 and O9 are unscored warm-ups.
Output goes to Mage.Tests/target/mirrors. Read the log for per-decision
milliseconds and live actions. Skill 3 uses each bot's native search budget.
"""
import os
import re
import statistics
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
TESTS = HERE.parents[1]
ROOT = TESTS.parent
OUTPUT = TESTS / "target" / "mirrors"
ORIGINAL = "964d8487a099331d6fa091d4cde3460878879935"
MONTE = "54ccbd68b32f9d018195b1053a60bbce4b031583"
# Keep the earlier 12 matches per rival, then add four midrange,
# two creature and two control mirrors per rival. Reverse seats in each pair.
SERIES = (
    "M8 O9 O0 O1 M1 M0 M2 M3 O3 O2 O4 O5 M5 M4 "
    "O30 O31 M31 M30 M20 M21 O21 O20 O10 O11 M11 M10 "
    "O22 O23 M23 M22 M24 M25 O25 O24 O32 O33 M33 M32 M12 M13 O13 O12"
)


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT).decode("utf8")


def sources(folder):
    # Give the original plugin private names so both MAD versions can use
    # their own search helpers on the same engine in one process.
    for ref, plugin in [(ORIGINAL, "AI.MAD"), (MONTE, "AIMCTS")]:
        base = f"Mage.Server.Plugins/Mage.Player.{plugin}/src/mage/player/ai"
        files = git("ls-tree", "-r", "--name-only", ref, base).splitlines()
        classes = re.compile(r"\b(" + "|".join(Path(f).stem for f in files) + r")\b")
        for path in files:
            if not path.endswith(".java"):
                continue
            source = git("show", f"{ref}:{path}")
            name = Path(path).name
            if ref == ORIGINAL:
                source = classes.sub(r"Old\1", source)
                source = source.replace("mage.player.ai.mad.optimizers", "mage.player.ai.oldmad.optimizers")
                source = source.replace("mage.player.ai.util", "mage.player.ai.oldutil")
                name = "Old" + name
            (folder / name).write_bytes(source.encode("utf8"))


STRESS = "O0 O1 M1 M0 M10 M11 O11 O10 O20 O21 M21 M20 M2 M3 O3 O2 O12 O13 M13 M12 M22 M23 O23 O22 O4 O5 M5 M4 M14 M15 O15 O14 O24 O25 M25 M24 M6 M7 O7 O6 O16 O17 M17 M16 M26 M27 O27 O26 O8 O9 M9 M8 M18 M19 O19 O18 O28 O29 M29 M28".split()


def summarize(log, stress=False):
    libraries = {}
    times = {}
    results = {}
    decisions = {}
    for line in log.read_text(encoding="utf8").splitlines():
        if not line.startswith("@"):
            continue
        _, event, data = line.split(" ", 2)
        if event == "GAME":
            code = data
            seat = 0
            turns = {}
            calls = attacks = 0
        elif event == "DECK":
            cards = data.split(" ", 1)[1]
            key = (int(code[1:]) // 2, seat)
            if libraries.setdefault(key, cards) != cards or len(cards.split(",")) != 60:
                raise ValueError(f"Library mismatch in {code}")
            seat += 1
        elif event == "TURN":
            turn, active, _ = data.split()
            turns[turn] = [active, 0]
        elif event == "D":
            turn, bot, action, elapsed, _ = data.split(" ", 4)
            if bot == "New" and action == "A":
                calls += 1
            if bot == turns[turn][0]:
                turns[turn][1] += int(elapsed)
        elif event == "LOG" and data.startswith("New attacks "):
            attacks += 1
        elif event == "GUARD":
            print("Forced pass", code, data)
        elif event == "END":
            if not data.endswith("errors=0") or seat != 2:
                raise RuntimeError(data)
            if code in (("M38",) if stress else ("M8", "O9")):
                continue
            rival = "Old" if code[0] == "O" else "MC"
            decks = ("devotion", "tempo", "artifacts") if stress else ("red", "blue", "green", "white")
            deck = decks[int(code[1:]) // 10]
            winner = data.split()[2] if " is the winner" in data else "draw"
            for group in [(rival, deck), (rival, "all")]:
                record = results.setdefault(group, [0, 0, 0])
                record[("New", rival, "draw").index(winner)] += 1
                totals = decisions.setdefault(group, [0, 0])
                totals[0] += attacks
                totals[1] += calls
            print(data, "MAD attacks / attacker decisions", attacks, "/", calls)
            for bot, elapsed in turns.values():
                times.setdefault((code[0], bot), []).append(elapsed)
    for group, record in sorted(results.items()):
        print(*group, "MAD wins/losses/draws", *record,
              "attacks / attacker decisions", *decisions[group])
    for key, samples in sorted(times.items()):
        print(*key, len(samples), "own turns, thinking ms, mean/median/max",
              round(statistics.mean(samples), 1), statistics.median(samples), max(samples))


def main():
    stress = sys.argv[1:] == ["--stress"]
    codes = STRESS if stress else sys.argv[1:] or SERIES.split()
    if not all(re.fullmatch("[OM][0-3]?[0-9]", code) for code in codes):
        raise ValueError("Use codes like O0 O1 M0 M1")
    report = TESTS / "target/surefire-reports/TEST-org.mage.test.AI.basic.MadPriorityTest.xml"
    cp = ET.parse(report).find(".//property[@name='java.class.path']").get("value")
    OUTPUT.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUTPUT) as temp:
        folder = Path(temp)
        sources(folder)
        subprocess.run(["javac", "--release", "8", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cp, "-d", temp, str(HERE / "Arena.java"),
                        *map(str, folder.glob("*.java"))], check=True)
        if stress:
            import concurrent.futures
            import shutil

            def batch(i):
                work = folder / str(i)
                (work / "db").mkdir(parents=True)
                shutil.copyfile(TESTS / "db/cards.h2.mv.db", work / "db/cards.h2.mv.db")
                schedule = [codes[j * 6 + (i + 2 * (j // 2)) % 6] for j in range(10)]
                log = OUTPUT / f"stress-{i}.log"
                with log.open("wb") as stream:
                    subprocess.run(["java", "-Xmx4g", "-XX:ActiveProcessorCount=3", "-Dmad.stress=true",
                                    "-Dfile.encoding=UTF-8", "-Dxmage.tests.fastScanDb=true",
                                    "-cp", temp + os.pathsep + cp, "Arena", "M38", *schedule],
                                   cwd=work, stdout=stream, check=True)
                return log

            # Private databases and equal CPU settings across runs. M38 warms each JVM.
            with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
                logs = list(pool.map(batch, range(6)))
            combined = OUTPUT / "stress.log"
            combined.write_bytes(b"\n".join(log.read_bytes() for log in logs))
            summarize(combined, True)
            return
        log = OUTPUT / "matches.log"
        with log.open("wb") as stream:
            subprocess.run(["java", "-Xmx4g", "-Dfile.encoding=UTF-8", "-Dxmage.tests.fastScanDb=true",
                            "-cp", temp + os.pathsep + cp, "Arena", *codes],
                           cwd=TESTS, stdout=stream, check=True)
        summarize(log)


if __name__ == "__main__":
    main()
