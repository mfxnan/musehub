#pragma once
// Shim minimal: header Windows SDK ini tidak ada di MinGW.
typedef struct EventRegistrationToken { __int64 value; } EventRegistrationToken;
