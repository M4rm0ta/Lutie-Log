"""Replay pinned public clips with the Android app's actual detector and counters."""
import argparse
import hashlib
from pathlib import Path
import subprocess
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "com.example.lutielog.squatlab"
TEST_CLASS = "com.example.lutielog.pose.PoseExperimentTest"
CLIPS = {
    "side.mp4": ("https://videos.pexels.com/video-files/8837221/8837221-hd_1080_2048_25fps.mp4", "43d04e787f559d041469295e1de93a619f7cfd7d8e18957b7d93fcc240c7cf85"),
    "oblique.mp4": ("https://videos.pexels.com/video-files/4838220/4838220-hd_1080_1920_24fps.mp4", "c3d73b4694c6042161264b686cf0365547ef9b15d3a415aee809cc7e6e95f916"),
    "pushup.mp4": ("https://videos.pexels.com/video-files/4964649/4964649-hd_1920_1080_25fps.mp4", "ae8c7f1df9f5727bdd26d22b204ba63f21a48b1d3dc2ff13d1eb81d028cd5251"),
    "pullup.webm": ("https://upload.wikimedia.org/wikipedia/commons/1/15/Pull-ups_-_exercise_demonstration_video.webm", "1ddf02c690c6da9d27c9ca50453d2df212d777bb402203af116b70bf27a2227d"),
}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb", help="Path to Android SDK platform-tools/adb")
    parser.add_argument("--serial", help="ADB device serial, if multiple devices are connected")
    parser.add_argument("--camera", action="store_true", help="Also sample 60 live camera frames")
    parser.add_argument("--report", type=Path, help="Optional destination for the full test output")
    args = parser.parse_args()
    adb = [args.adb] + (["-s", args.serial] if args.serial else [])
    lab = ROOT / "build/pose-experiment"
    clips = lab / "clips"
    clips.mkdir(parents=True, exist_ok=True)

    def device(*command, **kwargs):
        return subprocess.run([*adb, *command], check=True, **kwargs)

    device("shell", "run-as", PACKAGE, "mkdir", "-p", "files/pose-lab")
    for name, (source, digest) in CLIPS.items():
        clip = clips / name
        if not clip.exists():
            request = urllib.request.Request(source,
                                             headers={"User-Agent": "LutieLog-Pose-Lab/1.0"})
            with urllib.request.urlopen(request, timeout=60) as response:
                payload = response.read()
            if hashlib.sha256(payload).hexdigest() != digest:
                raise ValueError(f"Unexpected content for {name}")
            clip.write_bytes(payload)
        if hashlib.sha256(clip.read_bytes()).hexdigest() != digest:
            raise ValueError(f"Unexpected checksum for {clip}")
        temporary = f"/data/local/tmp/{PACKAGE}-{digest}.mp4"
        device("push", str(clip), temporary)
        try:
            device("shell", f"cat {temporary} | run-as {PACKAGE} sh -c 'cat > files/pose-lab/{name}'")
            actual = device("shell", "run-as", PACKAGE, "sha256sum", f"files/pose-lab/{name}",
                            capture_output=True, text=True).stdout.split()[0]
            if actual != digest:
                raise ValueError(f"Device copy is incomplete for {name}")
        finally:
            device("shell", "rm", "-f", temporary)

    since = device("shell", "date", "+%s", capture_output=True, text=True).stdout.strip() + ".000"
    target = TEST_CLASS if args.camera else TEST_CLASS + "#replayAnnotatedClipsWithTheProductionPipeline"
    run = device("shell", "am", "instrument", "-w", "-e", "class", target, "-e", "poseClips", "true",
                 "-e", "poseCamera", str(args.camera).lower(), PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner",
                 capture_output=True, encoding="utf-8", errors="replace")
    log = device("logcat", "-d", "-v", "brief", "-T", since, "-s", "PoseExperiment:I",
                 capture_output=True, encoding="utf-8", errors="replace")
    report = run.stdout + "\n" + log.stdout
    print(report)
    if args.report:
        args.report.write_text(report, encoding="utf-8")
    if "OK (" not in run.stdout:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
