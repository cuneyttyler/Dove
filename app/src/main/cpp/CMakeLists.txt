cmake_minimum_required(VERSION 3.22.1)
project("androidpiano")

find_package(oboe REQUIRED CONFIG)

add_library(
    androidpiano
    SHARED
    InsLoader.cpp
    PianoEngine.cpp
    jni_bridge.cpp
)

target_link_libraries(
    androidpiano
    oboe::oboe
    log
)
