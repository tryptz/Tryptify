// Put before every file of the DSP on Apple's systems, whose math.h still has
// System V's names for its old matherr() as macros. OVERFLOW is a parameter's
// name in the phone's Shaper. Read once here, and the names given back.
#pragma once
#include <math.h>
#undef DOMAIN
#undef SING
#undef OVERFLOW
#undef UNDERFLOW
#undef TLOSS
#undef PLOSS
