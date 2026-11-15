"""Read-only, bounded source extraction using the locally verified JADX MCP JAR.

Usage: python focused_jadx.py photos|snapchat
Inputs and outputs remain in ignored validation; never reads app-private data.
"""
import json
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[3]
BASE = ROOT.parent / "validation" / "memories-re-20261113"
JAVA = r"C:\Program Files\Android\Android Studio\jbr\bin\java.exe"
JAR = ROOT.parent / ".toolcache/reverse/jadx-headless-mcp-0.7.1-all.jar"
TARGETS = {
    "photos": [
        "com.google.android.apps.photos.memories.data.hiddendate.scheduler.MemoriesDateHidingWorker",
    ],
    "snapchat": [
        "com.snap.memories.lib.featuredstories.FeaturedStoriesFetchDurableJob",
        "com.snap.memories.lib.featuredstories.ScheduleSnapClientGenerationDurableJob",
        "com.snap.memories.lib.faceclustering.job.FaceClusteringJob",
    ],
}

def main():
    app = sys.argv[1]
    destination = BASE / app / "focused-jadx"
    destination.mkdir(exist_ok=True)
    process = subprocess.Popen(
        [JAVA, "-Xmx2048m", "-jar", str(JAR)],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
        text=True, encoding="utf-8",
    )
    request_id = 0

    def call(method, params):
        nonlocal request_id
        request_id += 1
        request = {"jsonrpc": "2.0", "id": request_id, "method": method, "params": params}
        process.stdin.write(json.dumps(request) + "\n")
        process.stdin.flush()
        while True:
            line = process.stdout.readline()
            if not line:
                raise RuntimeError(f"JADX exited: {process.poll()}")
            try:
                reply = json.loads(line)
            except json.JSONDecodeError:
                continue
            if reply.get("id") == request_id:
                return {"request": request, "response": reply}

    try:
        call("initialize", {"protocolVersion": "2024-11-05", "capabilities": {}, "clientInfo": {"name": "gallery-memory-research", "version": "1"}})
        process.stdin.write(json.dumps({"jsonrpc": "2.0", "method": "notifications/initialized", "params": {}}) + "\n")
        process.stdin.flush()
        result = call("tools/call", {"name": "load_apk", "arguments": {"path": str(BASE / app / "base.apk"), "threads": 1, "code_cache_size": 8, "resources": "none"}})
        (destination / "load.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
        print(app, "loaded", flush=True)
        for class_name in TARGETS[app]:
            method = "b" if app == "photos" else "<init>"
            result = call("tools/call", {"name": "get_method_smali", "arguments": {"class_name": class_name, "method_name": method, "max_bytes": 48000}})
            (destination / f"{class_name}.method.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
            error = result["response"].get("error")
            print(class_name, "error: " + str(error) if error else "response saved", flush=True)
    finally:
        process.terminate()
        process.wait(timeout=15)

if __name__ == "__main__":
    main()
