# 0.5.0 audio and video diagnostics

Native audio: AAudio shared output, requested low-latency mode, PCM16 stereo, negotiated rate/channel count, bounded writes with partial-write tracking, per-stream cleanup. A 440 Hz synthetic tone is capped at 10% full scale and runs for three seconds; volume defaults to 25% of that cap. Audio focus loss or activity pause stops playback. No microphone permission. A host C++ test checks PCM amplitude, silence, stereo equality and phase continuity.

Video: choose a local content URI via Android's document picker, then play using VideoView/MediaPlayer. Android handles supported codecs and AV timing. Volume applies on preparation. Stop, completion, focus loss and pause release playback; restart explicitly. No network permission, no bundled commercial assets. URI permission is session-only.

Device validation: start native tone, adjust volume, stop, repeat, switch apps, verify focus loss. Select a short supported MP4 with sound, play, verify visible video and audible sound, stop, reopen, test unsupported file. Test on a real ARM64 Android device. CI verifies compilation and PCM test, not device playback.

Not implemented: Nintendo Switch audio services, game sound banks, proprietary cinematic codecs, custom AV synchronization or gameplay. No claim of game compatibility.
