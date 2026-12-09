cmake_minimum_required(VERSION 3.22.1)

project("retroflac" LANGUAGES C)

add_library(retroflac SHARED
    retroflac.c
    retrowav.c
    retrodsd.c
    retro_dsp.c
    retro_direct_hook.c
)

target_compile_definitions(retroflac PRIVATE
    _FILE_OFFSET_BITS=64
)

target_link_libraries(retroflac PRIVATE
    m
    log
)

target_link_options(retroflac PRIVATE
    "-Wl,-z,max-page-size=16384"
)
