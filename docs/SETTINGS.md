# Interface & Settings

The launcher groups device diagnostics and game data management, shows current settings, and disables Play until real game execution exists. Share diagnostics opens the Android chooser with the visible summary, device information and configuration (no raw inventory or file paths).

Graphics settings: 30/60 FPS software pacing or display sync (FIFO); 50/75/100% requested native surface buffer dimensions. Driver capabilities and refresh rate determine actual extent/presentation. Not a game resolution setting yet. Volume is shared with the media diagnostic. Input sensitivity/opacity share the existing input_settings preferences, preserving older values. Restore defaults does not remove game data.

Device verification: change settings, reopen each test, check requested vs actual Vulkan extent, frame pacing, volume and controls, restart app, reset preferences, verify data folder still selected. CI checks pure configuration functions; no device UI test is automated.
