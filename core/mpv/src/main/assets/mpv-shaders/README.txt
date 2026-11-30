mpv user shaders for the on-demand player's Upscaler setting (Settings > Player > mpv).

Taken unchanged from FFmpeg Forge 3.0.1.1 (github.com/Aaronstanley78/FFmpeg-Forge-Desktop, commit 0303a18,
Source/shaders/), which is GNU GPL v3.0, like MagStrem AI. The shaders port third-party algorithms whose
licences are in SHADER_LICENSES.txt (kept with these files, as those licences require):

  FSR.glsl      AMD FidelityFX Super Resolution 1.0 (EASU + RCAS)   MIT
  NIS.glsl      NVIDIA Image Scaling 1.0.3                          MIT
  SGSR.glsl     Snapdragon Game Super Resolution 1                  BSD-3-Clause
  Anime4K.glsl  Anime4K v4.0 (bloc97)                               MIT

The {{...}} placeholders are filled in by MpvShaders.render (the same formulas FFmpeg Forge uses) before the
file is handed to mpv; nothing in these files is run anywhere but mpv's GPU shader compiler.
