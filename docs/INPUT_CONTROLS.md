# 0.6.0 input diagnostic

Open Mobile Controls Test from the launcher. Landscape layout: two virtual sticks and twelve digital controls (A/B/X/Y/LB/RB/LT/RT/D-pad). Touch pointer IDs are tracked independently; button ownership is retained until release. Movement and look axes are radial-normalized, positive Y means down. Look sensitivity and UI opacity are saved locally. Physical gamepads use Android joystick and gamepad events; common right-stick mappings, hats, triggers and digital buttons are supported. Mapping varies by controller. Strongest stick magnitude wins per stick; buttons are OR-combined. Device removal, focus loss and pause clear input.

JNI publishes a mutex-protected C++ snapshot with sequence counter, four clamped axes and a 12-bit button mask. No game-specific action mapping, haptics or Nintendo Switch HID service integration. No original game code runs.

Validation: verify simultaneous sticks and buttons, pointer release/cancel, sensitivity/opacity, reconnect gamepad, trigger and D-pad, background/resume. CI tests radial normalization and native snapshot bounds/reset; real-device touch/gamepad tests are not automated.
