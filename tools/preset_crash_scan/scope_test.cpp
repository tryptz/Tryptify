// The favourites list Next and Previous walk (app/src/main/cpp/preset_scope.h).
#include "preset_scope.h"

#include <cstdio>

static int failed = 0;
static void check(const char* what, bool ok) {
    if (!ok) ++failed;
    printf("%s  %s\n", ok ? "ok   " : "WRONG", what);
}

int main() {
    std::mt19937 rng{1};
    PresetScope s;
    check("empty at first", s.Empty());
    s.Set({7, 3, 9}, 3);
    check("next is the one after, in the list's order", s.Next(3) == 9 && s.Next(7) == 3);
    check("next goes round", s.Next(9) == 7);
    check("previous is the one before", s.Previous(3) == 7 && s.Previous(9) == 3);
    check("previous goes round", s.Previous(7) == 9);
    bool inside = true, moved = true;
    for (int i = 0; i < 200; ++i) {
        const auto r = s.Random(3, rng);
        inside &= r == 7 || r == 9;
        moved &= r != 3;
    }
    check("a shuffle stays in the list and moves", inside && moved);
    s.Set({7, 9}, 3);
    check("the showing one taken off: next is what followed it", s.Next(3) == 9);
    check("and previous what came before", s.Previous(3) == 7);
    s.Set({7, 9}, 9);
    s.Set({7}, 9);
    check("the last one taken off", s.Next(9) == 7 && s.Previous(9) == 7);
    check("a list of one", s.Next(7) == 7 && s.Previous(7) == 7 && s.Random(7, rng) == 7);
    s.Set({}, 7);
    check("emptied", s.Empty());
    return failed ? 1 : 0;
}
