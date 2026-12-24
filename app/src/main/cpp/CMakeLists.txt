cmake_minimum_required(VERSION 3.22.1)
project(lumen_audio LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# 1. Prune unused Oboe software resamplers and flowgraph converters (~300 KB size saving)
# Since Bit-Perfect mode strictly forbids software rate conversion, we disable conversion
set(OBOE_DISABLE_CONVERSION ON CACHE BOOL "Exclude data conversion source files and features" FORCE)

# 2. Add Oboe as a subproject
add_subdirectory(oboe ./oboe-bin)

# 3. Lumen Lean Audio Engine & JNI Bridge
add_library(lumen_audio SHARED
    OboeStreamEngine.cpp
    LumenOboeJni.cpp
    FloatDspNative.cpp
)

target_include_directories(lumen_audio PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/oboe/include
)

# 4. Aggressive size and performance optimization flags
target_compile_options(lumen_audio PRIVATE
    -O3
    -flto
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -fno-exceptions
    -fno-rtti
)

target_link_options(lumen_audio PRIVATE
    -flto
    -Wl,--gc-sections
    -Wl,-s
)

if(ANDROID_ABI STREQUAL "armeabi-v7a")
    target_compile_options(lumen_audio PRIVATE -mfpu=neon)
endif()

# 5. Link Oboe, Android native audio/hardware, and logging
target_link_libraries(lumen_audio PRIVATE
    oboe
    android
    log
)
