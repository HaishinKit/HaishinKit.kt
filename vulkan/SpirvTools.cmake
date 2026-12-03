# The gitlinks pin SPIRV-Tools b1d2dc27 (v2026.5 plus validator fixes)
# and the compatible SPIRV-Headers revision specified by its DEPS file.
# Only the core validator is linked; executables, tests and optimizer targets are excluded.
# Require a host interpreter capable of running the pinned generator scripts.
find_package(Python3 3.8 REQUIRED COMPONENTS Interpreter)

set(SPIRV_SKIP_EXECUTABLES ON CACHE BOOL "" FORCE)
set(SPIRV_SKIP_TESTS ON CACHE BOOL "" FORCE)
set(SPIRV_WERROR OFF CACHE BOOL "" FORCE)
set(SPIRV_TOOLS_BUILD_STATIC ON CACHE BOOL "" FORCE)
set(SPIRV-Headers_SOURCE_DIR "${CMAKE_CURRENT_LIST_DIR}/vendor/SPIRV-Headers")
add_subdirectory("${CMAKE_CURRENT_LIST_DIR}/vendor/SPIRV-Tools"
                 "${CMAKE_CURRENT_BINARY_DIR}/spirv-tools" EXCLUDE_FROM_ALL)
set_target_properties(SPIRV-Tools-static PROPERTIES POSITION_INDEPENDENT_CODE ON)
