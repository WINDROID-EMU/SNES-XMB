cmake_minimum_required(VERSION 3.22.1)
project(snesdroid)

set(CORE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../..")
set(LIBRETRO_COMM_DIR "${CORE_DIR}/libretro/libretro-common")

include_directories(
    "${CORE_DIR}/libretro"
    "${LIBRETRO_COMM_DIR}/include"
    "${CORE_DIR}"
    "${CORE_DIR}/apu"
    "${CORE_DIR}/apu/bapu"
)

add_definitions(
    -DANDROID
    -D__LIBRETRO__
    -DHAVE_STRINGS_H
    -DRIGHTSHIFT_IS_SAR
    -DGIT_VERSION=" android-xmb"
)

set(CORE_SOURCES_C
    "${CORE_DIR}/filter/snes_ntsc.c"
)

set(CORE_SOURCES_CXX
    "${CORE_DIR}/filter/xbrz.cpp"
    "${CORE_DIR}/apu/apu.cpp"
    "${CORE_DIR}/apu/bapu/dsp/sdsp.cpp"
    "${CORE_DIR}/apu/bapu/smp/smp.cpp"
    "${CORE_DIR}/apu/bapu/smp/smp_state.cpp"
    "${CORE_DIR}/bsx.cpp"
    "${CORE_DIR}/c4.cpp"
    "${CORE_DIR}/c4emu.cpp"
    "${CORE_DIR}/cheats.cpp"
    "${CORE_DIR}/cheats2.cpp"
    "${CORE_DIR}/clip.cpp"
    "${CORE_DIR}/conffile.cpp"
    "${CORE_DIR}/controls.cpp"
    "${CORE_DIR}/cpu.cpp"
    "${CORE_DIR}/cpuexec.cpp"
    "${CORE_DIR}/cpuops.cpp"
    "${CORE_DIR}/crosshairs.cpp"
    "${CORE_DIR}/dma.cpp"
    "${CORE_DIR}/dsp.cpp"
    "${CORE_DIR}/dsp1.cpp"
    "${CORE_DIR}/dsp2.cpp"
    "${CORE_DIR}/dsp3.cpp"
    "${CORE_DIR}/dsp4.cpp"
    "${CORE_DIR}/fxinst.cpp"
    "${CORE_DIR}/fxemu.cpp"
    "${CORE_DIR}/gfx.cpp"
    "${CORE_DIR}/globals.cpp"
    "${CORE_DIR}/memmap.cpp"
    "${CORE_DIR}/obc1.cpp"
    "${CORE_DIR}/msu1.cpp"
    "${CORE_DIR}/ppu.cpp"
    "${CORE_DIR}/stream.cpp"
    "${CORE_DIR}/sa1.cpp"
    "${CORE_DIR}/sa1cpu.cpp"
    "${CORE_DIR}/screenshot.cpp"
    "${CORE_DIR}/sdd1.cpp"
    "${CORE_DIR}/sdd1emu.cpp"
    "${CORE_DIR}/seta.cpp"
    "${CORE_DIR}/seta010.cpp"
    "${CORE_DIR}/seta011.cpp"
    "${CORE_DIR}/seta018.cpp"
    "${CORE_DIR}/snapshot.cpp"
    "${CORE_DIR}/snes9x.cpp"
    "${CORE_DIR}/spc7110.cpp"
    "${CORE_DIR}/srtc.cpp"
    "${CORE_DIR}/tile.cpp"
    "${CORE_DIR}/tileimpl-n1x1.cpp"
    "${CORE_DIR}/tileimpl-n2x1.cpp"
    "${CORE_DIR}/tileimpl-h2x1.cpp"
    "${CORE_DIR}/sha256.cpp"
    "${CORE_DIR}/bml.cpp"
    "${CORE_DIR}/movie.cpp"
    "${CORE_DIR}/fscompat.cpp"
    "${CORE_DIR}/libretro/libretro.cpp"
)

add_library(snesdroid SHARED
    snes_jni.cpp
    ${CORE_SOURCES_C}
    ${CORE_SOURCES_CXX}
)

set(MESEN2_DIR "${CORE_DIR}/external/mesen2")
file(GLOB_RECURSE MESEN2_CORE_SRC "${MESEN2_DIR}/Core/*.cpp")
file(GLOB_RECURSE MESEN2_UTIL_CPP "${MESEN2_DIR}/Utilities/*.cpp")
file(GLOB_RECURSE MESEN2_UTIL_C "${MESEN2_DIR}/Utilities/*.c")
file(GLOB_RECURSE MESEN2_7Z_C "${MESEN2_DIR}/SevenZip/*.c")
file(GLOB_RECURSE MESEN2_LUA_C "${MESEN2_DIR}/Lua/*.c")

add_library(mesen2_core STATIC
    mesen_bridge.cpp
    ${MESEN2_CORE_SRC}
    ${MESEN2_UTIL_CPP}
    ${MESEN2_UTIL_C}
    ${MESEN2_7Z_C}
    ${MESEN2_LUA_C}
)

target_include_directories(mesen2_core PUBLIC
    "${MESEN2_DIR}"
    "${MESEN2_DIR}/Core"
    "${MESEN2_DIR}/Utilities"
)

target_compile_options(mesen2_core PRIVATE
    $<$<COMPILE_LANGUAGE:CXX>:-std=c++17>
    $<$<COMPILE_LANGUAGE:CXX>:-fexceptions>
    -O3
    -Wno-switch
    -Wno-unused-function
    -Wno-sign-compare
)

target_link_libraries(snesdroid
    mesen2_core
    android
    jnigraphics
    log
)
