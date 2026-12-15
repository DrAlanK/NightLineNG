cmake_minimum_required(VERSION 3.22.1)
project(alan_rip_dpi C)

add_library(alan_rip_dpi SHARED alan_rip_dpi_jni.c)
target_compile_options(alan_rip_dpi PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
target_link_options(alan_rip_dpi PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(alan_rip_dpi log)
