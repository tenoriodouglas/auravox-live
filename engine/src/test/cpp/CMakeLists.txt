# Host-side unit tests for the DSP blocks (no Android needed).
#   cmake -S engine/src/test/cpp -B build/native-tests [-DAV_SANITIZE=ON] && cmake --build build/native-tests
#   ctest --test-dir build/native-tests --output-on-failure
cmake_minimum_required(VERSION 3.22)
project(auravoxlive_tests CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if (NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE RelWithDebInfo)
endif ()

set(ENGINE_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../../main/cpp")
option(AV_SANITIZE "Build with AddressSanitizer and UBSan" OFF)

add_executable(live_dsp_tests
        TestMain.cpp
        DspTests.cpp
        FeedbackTests.cpp
        PipelineTests.cpp
        VoiceTests.cpp
        CaptureTests.cpp
        ReverbTests.cpp
        ${ENGINE_SRC}/engine/LiveProcessor.cpp
        ${ENGINE_SRC}/aec/Aec3EchoCanceller.cpp
        ${ENGINE_SRC}/aec/WebRtcNoiseReducer.cpp)
target_include_directories(live_dsp_tests PRIVATE ${ENGINE_SRC} ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(live_dsp_tests PRIVATE -Wall -Wextra -Wno-unused-parameter -Werror)

# Exercises the real AEC3 when tools/build-webrtc-apm.sh host has been run.
set(APM_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/webrtc-apm/host")
if (EXISTS "${APM_DIR}/lib/libwebrtc-audio-processing-2.a")
    file(GLOB ABSL_LIBS "${APM_DIR}/lib/libabsl_*.a")
    target_include_directories(live_dsp_tests SYSTEM PRIVATE "${APM_DIR}/include/webrtc-audio-processing-2" "${APM_DIR}/include")
    target_compile_definitions(live_dsp_tests PRIVATE AV_HAVE_WEBRTC_APM WEBRTC_POSIX WEBRTC_LINUX)
    find_package(Threads REQUIRED)
    target_link_libraries(live_dsp_tests "${APM_DIR}/lib/libwebrtc-audio-processing-2.a"
            -Wl,--start-group ${ABSL_LIBS} -Wl,--end-group Threads::Threads)
    message(STATUS "AEC3 tests enabled")
else ()
    message(STATUS "AEC3 tests skipped (no host build of WebRTC APM)")
endif ()

if (AV_SANITIZE)
    target_compile_options(live_dsp_tests PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer -fno-sanitize-recover=all)
    target_link_options(live_dsp_tests PRIVATE -fsanitize=address,undefined)
endif ()

enable_testing()
add_test(NAME live_dsp_tests COMMAND live_dsp_tests)
