cmake_minimum_required(VERSION 3.22.1)
project(nightline_oob C)

add_library(nightline_oob SHARED oob_jni.c)
target_compile_options(nightline_oob PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
target_link_options(nightline_oob PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(nightline_oob log)
