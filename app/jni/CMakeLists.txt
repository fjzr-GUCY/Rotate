cmake_minimum_required(VERSION 3.18)
project(rotate_native C CXX)

# Everything native in this app goes into one shared object. For now it is a probe
# that proves the toolchain end to end: cross-compiled, packaged, and loaded by the
# runtime on a real device.
add_library(rotate SHARED bridge.c)

target_compile_options(rotate PRIVATE -O2 -Wall -Wextra)
target_link_libraries(rotate log)
