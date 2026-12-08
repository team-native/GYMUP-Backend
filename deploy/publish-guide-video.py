"""Run on the VM after receiving user-owned videos via SFTP.
Requires ffprobe (Ubuntu ffmpeg package). Only validates and publishes an explicit ID.
python3 publish-guide-video.py bench
"""
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys

exercise_id = sys.argv[1]
assert re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", exercise_id), "Invalid ID"
catalog = json.loads(Path("/home/ubuntu/gymup/spec/exercise-catalog.json").read_text())
assert exercise_id in {row["exerciseId"] for row in catalog}, "Unknown exercise ID"
source = Path("/home/ubuntu/gymup-video-incoming") / (exercise_id + ".mp4")
assert source.is_file() and not source.is_symlink(), "Upload a regular MP4 file first"
assert source.stat().st_size <= 50 * 1024 * 1024, "Maximum 50 MiB"
probe = json.loads(subprocess.check_output(["ffprobe", "-v", "error", "-show_format", "-show_streams", "-of", "json", str(source)], text=True))
video = next(stream for stream in probe["streams"] if stream["codec_type"] == "video")
assert 5 <= float(probe["format"]["duration"]) <= 8, "Duration must be 5 to 8 seconds"
assert abs(video["width"] / video["height"] - 16 / 9) < 0.02, "Aspect ratio must be 16:9"
assert video["codec_name"] == "h264" and video.get("pix_fmt") == "yuv420p", "Use H.264 yuv420p for iOS"
assert all(s["codec_type"] == "video" or (s["codec_type"] == "audio" and s["codec_name"] == "aac") for s in probe["streams"]), "Only video and optional AAC audio allowed"
root = Path("/home/ubuntu/gymup-guide-media")
root.mkdir(exist_ok=True)
temporary = root / (exercise_id + ".upload")
shutil.copyfile(source, temporary)
temporary.chmod(0o644)
temporary.replace(root / (exercise_id + ".mp4"))
print("Published /media/guides/" + exercise_id + ".mp4; verify on development and production HTTPS")
