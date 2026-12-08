# 0.4.0 graphics diagnostic

Open Vulkan graphics test on an ARM64 Android device. The native renderer selects a Vulkan GPU with a combined graphics/present queue, creates the surface and FIFO swapchain, compiles our GLSL during APK build, and displays a rotating perspective triangle. GPU API version is reported separately from the loader.

The worker thread owns native resources. Pause/destroy requests stop and join it; surface changes recreate the renderer. Finite acquire/fence timeouts are used, but driver waits during cleanup can still block. Device-lost/out-of-date errors end the test; reopening recreates the renderer. Per-swapchain-image present semaphores prevent premature reuse.

Only swapchain-owned images are used; a general GPU memory allocator, depth buffers, textures, game shaders, NVN compatibility and game rendering are not implemented. Device test: open, verify geometry and frame counter, rotate, background/resume, close/reopen, report GPU and failures. CI verifies APK contains ARM64 library and both SPIR-V assets.

Shader build reference: https://developer.android.com/ndk/guides/graphics/shader-compilers
