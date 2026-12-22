// SPDX-License-Identifier: MIT
#pragma once
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <iterator>

namespace PARegions {
enum Operation : uint8_t {
  Lookup, Material, Equipment, Property, Load8, Load32, Load64,
  Navigation, MaterialCount, Enrolled, Sector
};

// Keep scope invalidation and lookup selection tied to the same traversal.
inline constexpr uint32_t BeginCandidateList = 0xcb5e57;
inline constexpr uint32_t CandidateLookup = 0xcb637a;
inline constexpr uint32_t ActiveSessionLookup = 0xcb2bb1;

struct Region {
  uint32_t Address;
  Operation Kind;
  uint16_t Offset;
  uint8_t Size;
  uint32_t Checksum;
};
#include "PACatalogue.inc"

inline bool Active {};
#ifdef PABOX_ENABLE_IR_LAB
inline bool Trace {};
#else
inline constexpr bool Trace = false;
#endif
inline bool Batch {};
inline bool Rect {};
inline bool Courses {};
inline bool Sectors {};
// CRC32 is a compatibility check for the local overlay, not authentication.
inline bool Matches(std::FILE *File, uint32_t PC, size_t Size, uint32_t Expected) {
  unsigned char Data[1536];
  if (Size > sizeof(Data)) return false;
  if (std::fseek(File, PC - 0x400000, SEEK_SET) || std::fread(Data, 1, Size, File) != Size) return false;
  uint32_t CRC = ~0U;
  for (size_t i = 0; i < Size; ++i) {
    CRC ^= Data[i];
    for (unsigned j = 0; j < 8; ++j) {
      CRC = (CRC >> 1) ^ ((CRC & 1) ? 0xedb88320U : 0U);
    }
  }
  return ~CRC == Expected;
}

inline void Configure(const char *Path, bool CacheEnabled) {
  if (!Path) return;
  const char *Base = std::strrchr(Path, '/');
  Base = Base ? Base + 1 : Path;
  const char *Launch = std::getenv("PABOX_STEAM_FUTEX");
  const bool Local = Launch && !std::strcmp(Launch, "local") && std::getenv("PABOX_GAME") &&
                     !std::strcmp(Base, "PrisonArchitect.x86_64");
#ifdef PABOX_ENABLE_IR_LAB
  const char *Mode = std::getenv("PABOX_LAB_IR");
  if (Mode && std::strcmp(Mode, "7")) return;
  if (!Local && !(Mode && !std::strcmp(Base, "region-check"))) return;
  Trace = Mode && std::getenv("PABOX_LAB_REPORT");
  const bool QueryOnly = std::getenv("PABOX_QUERY_ONLY");
#else
  if (!Local) return;
  constexpr bool QueryOnly = false;
#endif
  auto File = std::fopen(Path, "rb");
  if (!File) return;
  // The material queries also depend on WorldObject::NumObjectsExtended.
  bool OK = Matches(File, 0xdc9580, 7, 0xed177124U);
  for (const auto &R : Entries) {
    if (!Matches(File, R.Address, R.Size, R.Checksum)) {
      OK = false;
      break;
    }
  }
  // JIT calls use process-local kernel addresses. Do not persist them.
  // Validate the loops, consumers and material dependencies together.
  const bool UseKernels = OK && !CacheEnabled && !QueryOnly;
  Batch = UseKernels &&
          Matches(File, 0xda914c, 99, 0xf2b8d836U) &&
          Matches(File, 0x77c740, 410, 0x53949d32U) &&
          Matches(File, 0xc15f0e, 152, 0x48a86fbdU) &&
          Matches(File, 0xc16020, 27, 0xe8fa2f2aU) &&
          Matches(File, 0xc14500, 1431, 0xe8ca0268U) &&
          Matches(File, 0xd9bcf0, 21, 0xc381cba8U) &&
          Matches(File, 0xdc9da0, 21, 0xd35256cdU) &&
          Matches(File, 0xdca270, 16, 0xdaf47d66U) &&
          Matches(File, 0xdc2b10, 65, 0x7a0c286bU) &&
          Matches(File, 0x1020150, 4, 0xa7fa9b97U) &&
          Matches(File, 0xbf78d0, 48, 0xfe519ad8U);
  // The rectangle kernel also depends on the outer loop and its stack layout.
  Rect = Batch && Matches(File, 0xda9030, 475, 0xdbdb092aU);
  // Validate both consumers and the complete candidate-list traversal.
  Courses = UseKernels &&
            Matches(File, 0xcafcc0, 129, 0x2a8a50f4U) &&
            Matches(File, 0xcb2bb0, 20, 0x9e8f7690U) &&
            Matches(File, 0xcb5e30, 1536, 0x834f648eU) &&
            Matches(File, 0xcb6430, 1536, 0x964b5113U) &&
            Matches(File, 0xcb6a30, 191, 0x9fdc89d3U);
  Sectors = UseKernels &&
            Matches(File, 0xce8630, 18, 0x17cac80eU) &&
            Matches(File, 0xce5e30, 98, 0xd9716377U) &&
            Matches(File, 0xce8570, 51, 0x6d948da9U);
  if (Courses) std::fprintf(stderr, "PA-IR course queries active\n");
  if (Sectors) std::fprintf(stderr, "PA-IR sector queries active\n");
  std::fclose(File);
  if (Rect) std::fprintf(stderr, "PA-IR rectangle scan active\n");
  if (Batch) std::fprintf(stderr, "PA-IR batches active\n");
  Active = OK;
  if (Local || Trace) std::fprintf(stderr, "PA-IR region checks %s\n", OK ? "passed" : "failed");
}

inline const Region *Find(uint64_t PC, uint64_t Target) {
  if (Courses && Target == 0xcafcc0 && (PC == CandidateLookup || PC == ActiveSessionLookup)) {
    static constexpr Region Course {0xcafcc0, Enrolled, 0, 0, 0};
    return &Course;
  }
  if (Sectors && Target == 0xce8630 && PC >= 0x400000 && PC < 0x1300000) {
    static constexpr Region Zone {0xce8630, Sector, 0, 0, 0};
    return &Zone;
  }
  if (Batch && PC >= 0x400000 && PC < 0x1300000) {
    static constexpr Region Nav {0xc14500, Navigation, 0, 0, 0};
    static constexpr Region Count {0xdc9580, MaterialCount, 0, 0, 0};
    if (Target == Count.Address) return &Count;
    if (Target == Nav.Address && PC >= 0xc15f47 && PC <= 0xc15f7d && (PC - 0xc15f47) % 18 == 0) return &Nav;
  }
  if (!Active || PC < 0x400000 || PC >= 0x1300000 || Target < Entries[0].Address ||
      Target > Entries[std::size(Entries)-1].Address) return nullptr;
  const auto End = std::end(Entries);
  const auto It = std::lower_bound(std::begin(Entries), End, Target,
    [](const Region &R, uint64_t Addr) { return R.Address < Addr; });
  return It != End && It->Address == Target ? It : nullptr;
}
inline void Report(uint64_t PC, uint64_t Target) {
  if (Trace) std::fprintf(stderr, "PA-IR inline %lx -> %lx\n", (unsigned long)PC, (unsigned long)Target);
}
} // namespace PARegions
