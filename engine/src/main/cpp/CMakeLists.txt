cmake_minimum_required(VERSION 3.22.1)
project(auravoxlive CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(oboe REQUIRED CONFIG)

add_library(auravoxlive SHARED
        aec/Aec3EchoCanceller.cpp
        aec/WebRtcNoiseReducer.cpp
        engine/LiveProcessor.cpp
        engine/LiveEngine.cpp
        jni/live-jni.cpp)

target_include_directories(auravoxlive PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(auravoxlive oboe::oboe android log)

# WebRTC APM (AEC3), built by tools/build-webrtc-apm.sh. Without it the engine
# still builds, with a pass-through canceller reported to the UI.
set(APM_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/webrtc-apm/${ANDROID_ABI}")
if (EXISTS "${APM_DIR}/lib/libwebrtc-audio-processing-2.a")
    file(GLOB ABSL_LIBS "${APM_DIR}/lib/libabsl_*.a")
    target_include_directories(auravoxlive PRIVATE "${APM_DIR}/include/webrtc-audio-processing-2" "${APM_DIR}/include")
    target_compile_definitions(auravoxlive PRIVATE AV_HAVE_WEBRTC_APM WEBRTC_POSIX WEBRTC_LINUX WEBRTC_ANDROID)
    target_link_libraries(auravoxlive
            "${APM_DIR}/lib/libwebrtc-audio-processing-2.a"
            -Wl,--start-group ${ABSL_LIBS} -Wl,--end-group)
    message(STATUS "Auravox Live: WebRTC AEC3 enabled (${APM_DIR})")
elseif (AV_REQUIRE_AEC3)
    message(FATAL_ERROR "WebRTC APM not found in ${APM_DIR}; run tools/build-webrtc-apm.sh android ${ANDROID_ABI}")
else ()
    message(WARNING "Auravox Live: WebRTC APM missing, echo cancellation disabled")
endif ()

target_compile_options(auravoxlive PRIVATE -O3 -ffast-math -fno-omit-frame-pointer -Wall -Wextra -Wno-unused-parameter)
target_link_options(auravoxlive PRIVATE -Wl,--gc-sections)
