# rnnoise, built into one shared library for the ABIs the app ships.
#
# The C sources are vendored unchanged under rnnoise/ (Xiph/Mozilla,
# BSD-3-Clause, see rnnoise/COPYING) so the build needs no network and
# the exact code that runs on his phone is the code in the repo.
cmake_minimum_required(VERSION 3.22.1)
project(bidikrnnoise C)

set(RNNOISE_DIR ${CMAKE_CURRENT_SOURCE_DIR}/rnnoise)

add_library(bidikrnnoise SHARED
        rnnoise_jni.c
        ${RNNOISE_DIR}/src/denoise.c
        ${RNNOISE_DIR}/src/pitch.c
        ${RNNOISE_DIR}/src/celt_lpc.c
        ${RNNOISE_DIR}/src/rnn.c
        ${RNNOISE_DIR}/src/rnn_data.c
        ${RNNOISE_DIR}/src/kiss_fft.c)

target_include_directories(bidikrnnoise PRIVATE
        ${RNNOISE_DIR}/include
        ${RNNOISE_DIR}/src
        ${RNNOISE_DIR})

target_compile_options(bidikrnnoise PRIVATE -O2 -fvisibility=hidden -Wno-unused-function)

target_link_libraries(bidikrnnoise m)
