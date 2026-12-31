// Off Apple's systems there is no AudioToolbox. The tests check what the
// readers give it: a packet becomes its own length of silence.
#include "../media.h"

namespace trmedia {
namespace {
class Silence final : public Decoder {
public:
    explicit Silence(const Track &t) : t_(t) {}
    void decode(const Packet &p, Pcm &out) override {
        out.rate = t_.rate;
        out.channels = t_.channels;
        out.isFloat = true;
        int n = t_.codec == Codec::Opus ? opusSamples(p.data, p.size) : t_.frameSamples;
        if (n == 0) n = static_cast<int>(scaleRound(p.duration, t_.rate, t_.timescale));
        out.addFloat(static_cast<size_t>(n));
    }
    void reset() override {}
    const char *name() const override { return "silence"; }
private:
    const Track t_;
};
}  // namespace
std::unique_ptr<Decoder> makeAppleDecoder(const Track &t) { return std::make_unique<Silence>(t); }
}  // namespace trmedia
