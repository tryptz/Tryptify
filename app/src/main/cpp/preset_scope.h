#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <random>
#include <utility>
#include <vector>

/**
 * The list Next, Previous, a shuffle and the timer keep to when a preset was
 * picked from the favourites: playlist indices in the order the browser shows
 * them. Empty means the whole playlist, which is the bridge's business.
 *
 * tools/preset_crash_scan/scope_test.cpp holds it.
 */
class PresetScope {
public:
    /** [current] is the preset showing, whose place is kept if the new list has lost it. */
    void Set(std::vector<uint32_t> list, uint32_t current) {
        Find(current);
        list_ = std::move(list);
    }

    bool Empty() const { return list_.empty(); }

    /** The one after [current], round to the first. Not to be asked when empty. */
    uint32_t Next(uint32_t current) {
        // A favourite just taken off left its place to the one after it.
        const bool here = Find(current);
        return list_[(at_ + (here ? 1 : 0)) % list_.size()];
    }

    /** The one before [current], round to the last. */
    uint32_t Previous(uint32_t current) {
        Find(current);
        return list_[(std::min(at_, list_.size()) + list_.size() - 1) % list_.size()];
    }

    /** Any but [current], unless it is the only one. */
    template<class Rng>
    uint32_t Random(uint32_t current, Rng& rng) {
        const bool here = Find(current);
        if (!here || list_.size() == 1) {
            return list_[std::uniform_int_distribution<size_t>(0, list_.size() - 1)(rng)];
        }
        const size_t pick = std::uniform_int_distribution<size_t>(0, list_.size() - 2)(rng);
        return list_[pick >= at_ ? pick + 1 : pick];
    }

private:
    bool Find(uint32_t current) {
        const auto found = std::find(list_.begin(), list_.end(), current);
        if (found == list_.end()) {
            return false;
        }
        at_ = static_cast<size_t>(found - list_.begin());
        return true;
    }

    std::vector<uint32_t> list_;
    /** Where the preset showing is, or was when it was last in the list. */
    size_t at_ = 0;
};
