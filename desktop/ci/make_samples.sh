#!/bin/sh
# Makes the test pictures provider.py serves (needs ffmpeg): a moving test card, so no one's video is in the repository.
cd "$(dirname "$0")"
ffmpeg -v error -y -f lavfi -i "testsrc2=s=1920x1080:r=25:d=20" -f lavfi -i "sine=440:d=20" -c:v libx264 -preset slow -b:v 700k -g 50 -pix_fmt yuv420p -c:a aac -b:a 48k -f mpegts sample.ts
ffmpeg -v error -y -f lavfi -i "smptehdbars=s=1280x720:r=25:d=90" -f lavfi -i "sine=330:d=90" -c:v libx264 -preset slow -crf 30 -g 50 -pix_fmt yuv420p -c:a aac -b:a 48k -movflags +faststart sample.mp4
ffmpeg -v error -y -f lavfi -i "color=black:s=1280x720:r=25:d=20" -f lavfi -i "anullsrc=r=48000:cl=stereo" -shortest -c:v libx264 -b:v 60k -g 50 -pix_fmt yuv420p -c:a aac -b:a 32k -f mpegts black.ts
ffmpeg -v error -y -f lavfi -i "sine=523:d=20" -ac 1 -b:a 48k -write_xing 0 -id3v2_version 0 radio.mp3
