#include "SkLoadICU.h"

extern "C" __declspec(dllexport) int kherry_skiko_load_icu() {
    return SkLoadICU() ? 1 : 0;
}
