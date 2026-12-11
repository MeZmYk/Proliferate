# mtg-ar bridge tool. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
# Measures startup: from starting the game process until the first game state arrives (the first
# JSON line on stdout = the mulligan decision, which carries the state). Usage:
#   python3 bridge/tools/startup-time.py [--cold] [--packed]
#   --cold    drop the OS file cache first (needs sudo, Linux)
#   --packed  run Forge from engine/forge/forge-run (cards in cardsfolder.zip) instead of forge-gui (loose files)
import json, os, subprocess, sys, time
B = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = os.path.join(B, "..", "engine", "forge", "forge-gui-desktop", "target",
                   "forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar")
if "--cold" in sys.argv:
    subprocess.run("sync; sudo -n sh -c 'echo 3 > /proc/sys/vm/drop_caches'", shell=True, check=True)
java = os.path.join(os.environ.get("JAVA_HOME", ""), "bin", "java") if os.environ.get("JAVA_HOME") else "java"
start = time.time()
p = subprocess.Popen([java, "-Xmx2048m", "-cp", os.path.join(B, "build") + os.pathsep + JAR, "mtgar.bridge.LiveGame",
                      "--seat1", "stdio", "--seat2", "ai", "--seed", "42", "--decks", os.path.join(B, "..", "engine", "decks")],
                     cwd=os.path.join(B, "..", "engine", "forge", "forge-run" if "--packed" in sys.argv else "forge-gui"),
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
line = p.stdout.readline()
elapsed = time.time() - start
p.kill()
err = p.stderr.read()
msg = json.loads(line)
print("first message: %s/%s, has state: %s" % (msg.get("type"), msg.get("kind"), "state" in msg))
print("Forge said: " + " | ".join(l for l in err.splitlines() if l.startswith("Read cards") or "archived" in l))
print("STARTUP %.1f s" % elapsed)
