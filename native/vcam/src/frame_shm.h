// Shared frame file between the Java app (writer) and the virtual camera source (reader).
//
//   %ProgramData%\GestureFX\vcam.frame
//   offset  0  u32  magic    'GFXV' (0x56584647)
//   offset  4  u32  version  1
//   offset  8  u32  width
//   offset 12  u32  height
//   offset 16  u32  format   1 = BGR24, top-down, tightly packed (width * 3 bytes per row)
//   offset 20  u32  reserved
//   offset 24  u64  counter  incremented after each complete frame (written last)
//   offset 64       pixel data
//
// Both sides map the same file, so the pages are shared. The reader never blocks the writer and vice versa.
#pragma once
#include <cstdint>

namespace gfx {
constexpr uint32_t kMagic = 0x56584647u;
constexpr uint32_t kVersion = 1;
constexpr uint32_t kHeaderSize = 64;
constexpr uint32_t kFormatBgr24 = 1;
// output size of the camera (what apps see); input frames of any size are scaled to this
constexpr uint32_t kOutW = 1280, kOutH = 720, kFps = 30;
constexpr uint32_t kMaxInput = 1920u * 1080u * 3u;

struct Header {
    uint32_t magic, version, width, height, format, reserved;
    volatile uint64_t counter;
};
}  // namespace gfx
