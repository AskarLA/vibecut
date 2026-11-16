cmake_minimum_required(VERSION 3.22.1)
project(vcwhisper C CXX)

# Только CPU, без OpenMP и нативной оптимизации под машину сборки.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)

# Архитектуру ARM не задаём: базовый armv8-a с NEON есть на любом 64-битном телефоне.
# Принудительный armv8.2-a+fp16 давал ошибку сборки и уронил бы старые телефоны (Cortex-A53).

set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O3")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -O3")

add_subdirectory(whisper.cpp whisper_build)

add_library(vcwhisper SHARED whisper_jni.cpp)
target_include_directories(vcwhisper PRIVATE whisper.cpp/include whisper.cpp/ggml/include)
target_link_libraries(vcwhisper whisper log android)
# Страницы 16 КБ (требование Android 15+).
target_link_options(vcwhisper PRIVATE -Wl,-z,max-page-size=16384)

# RNNoise (BSD-3, xiph v0.2) с вшитыми весами rnnoise_data.c — шумоподавление голоса.
set(RNN rnnoise/src)
add_library(vcaudio SHARED vcaudio_jni.cpp
    ${RNN}/denoise.c ${RNN}/rnn.c ${RNN}/pitch.c ${RNN}/kiss_fft.c ${RNN}/celt_lpc.c
    ${RNN}/nnet.c ${RNN}/nnet_default.c ${RNN}/parse_lpcnet_weights.c
    ${RNN}/rnnoise_tables.c ${RNN}/rnnoise_data.c)
target_include_directories(vcaudio PRIVATE rnnoise/include ${RNN})
target_compile_options(vcaudio PRIVATE -O2 -w)
target_link_libraries(vcaudio log)
target_link_options(vcaudio PRIVATE -Wl,-z,max-page-size=16384)
