#include "utterlane_engine.h"

#include <stdint.h>

#if UTTERLANE_ENGINE_API_VERSION_MAJOR != 1
#error "Unexpected Utterlane engine API major version"
#endif
#if UTTERLANE_ENGINE_API_VERSION_MINOR != 0
#error "Unexpected Utterlane engine API minor version"
#endif

_Static_assert(UTTERLANE_ENGINE_API_VERSION == ((UINT32_C(1) << 16) | UINT32_C(0)), "API version encoding changed");
_Static_assert((UTTERLANE_ENGINE_REQUIRED_CAPABILITIES & UTTERLANE_ENGINE_CAPABILITY_PARAKEET) != 0, "Parakeet capability missing");
_Static_assert((UTTERLANE_ENGINE_REQUIRED_CAPABILITIES & UTTERLANE_ENGINE_CAPABILITY_SESSION) != 0, "Session capability missing");
_Static_assert((UTTERLANE_ENGINE_REQUIRED_CAPABILITIES & UTTERLANE_ENGINE_CAPABILITY_STREAMING_DIARIZATION) != 0, "Diarization capability missing");

int main(void) {
    utterlane_engine_info info = {0};
    char error[16] = {0};
    if (utterlane_engine_api_version() != UTTERLANE_ENGINE_API_VERSION) return 1;
    if ((utterlane_engine_capabilities() & UTTERLANE_ENGINE_REQUIRED_CAPABILITIES) != UTTERLANE_ENGINE_REQUIRED_CAPABILITIES) return 2;
    if (utterlane_engine_get_info(&info) != UTTERLANE_ENGINE_OK) return 3;
    if (info.api_version != UTTERLANE_ENGINE_API_VERSION || !info.engine_name || !info.engine_version) return 4;
    if (utterlane_engine_check_compatibility(UTTERLANE_ENGINE_API_VERSION, UTTERLANE_ENGINE_REQUIRED_CAPABILITIES, error, sizeof(error)) != UTTERLANE_ENGINE_OK) return 5;
    if (utterlane_engine_check_compatibility(UINT32_C(2) << 16, UTTERLANE_ENGINE_REQUIRED_CAPABILITIES, error, sizeof(error)) != UTTERLANE_ENGINE_ERR_INCOMPATIBLE_API) return 6;
    return 0;
}
