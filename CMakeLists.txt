cmake_minimum_required(VERSION 3.15)
project(server CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_executable(server main.cpp)

# Path to your vJoy installation directory
set(VJOY_DIR "C:/Program Files/vJoy") 

if(WIN32)
    set(CMAKE_VS_GLOBALS "CppWinRTEnabled=true")
    
    if(EXISTS "${VJOY_DIR}/inc")
        target_include_directories(server PRIVATE "${VJOY_DIR}/inc")
        message(STATUS "Found vJoy headers at ${VJOY_DIR}/inc")
    else()
        message(FATAL_ERROR "vJoy 'inc' directory not found at ${VJOY_DIR}.")
    endif()

    target_link_libraries(server PRIVATE ws2_32 windowsapp)
    
    # Point explicitly to the x64 / amd64 library file to avoid x86/x64 mismatch
    if(EXISTS "${VJOY_DIR}/lib/amd64/vJoyInterface.lib")
        target_link_libraries(server PRIVATE "${VJOY_DIR}/lib/amd64/vJoyInterface.lib")
        message(STATUS "Linked vJoyInterface.lib (amd64/x64)")
    elseif(EXISTS "${VJOY_DIR}/lib/x64/vJoyInterface.lib")
        target_link_libraries(server PRIVATE "${VJOY_DIR}/lib/x64/vJoyInterface.lib")
        message(STATUS "Linked vJoyInterface.lib (x64)")
    else()
        message(FATAL_ERROR "Could not find x64 version of vJoyInterface.lib under ${VJOY_DIR}/lib/")
    endif()

elseif(UNIX)
    target_link_libraries(server PRIVATE pthread bluetooth)
endif()