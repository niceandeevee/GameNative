#ifndef PASS_ANALYSIS_HPP_INCLUDED
#define PASS_ANALYSIS_HPP_INCLUDED
#include <cstdint>
#include <set>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace vkBasalt
{
    // What one ReShade pass does with the settings it is built with, found by reading its SPIR-V. Anything not
    // understood is Normal, so a pass is only left out when its result is certain.
    enum class PassKind
    {
        Normal,
        CopiesPicture, // writes the back buffer's own pixel back (alpha: unchanged, or 1, which is what DXVK presents)
        WritesNothing, // discards every pixel
        WritesConstant, // the same fixed value everywhere, in every render target
    };

    class PassAnalysis
    {
    public:
        // specValues: SpecId -> bits, for the settings that differ from the shader's defaults.
        // pictureBindings: sampler bindings that read the back buffer texel for texel (no sRGB conversion).
        PassAnalysis(const std::vector<uint32_t>&                  spirv,
                     const std::unordered_map<uint32_t, uint32_t>& specValues,
                     const std::unordered_set<uint32_t>&           pictureBindings);

        PassKind kind(const std::string& vertexEntry, const std::string& fragmentEntry) const;

        struct Reads // what the result can depend on with these settings
        {
            std::unordered_set<uint32_t> samplers;         // bindings it samples
            std::unordered_set<uint32_t> mips;             // bindings it may sample below the top mip level
            std::unordered_set<uint32_t> sizes;            // bindings it asks the size of
            bool                         uniforms = false; // the uniform buffer (time, frame count, ...)
            bool                         discards = false;
            bool                         unknown  = false; // not understood: assume it depends on everything
        };
        Reads reads(const std::string& entry) const;

    private:
        struct Comp // one scalar: unknown, a constant, a component of the picture's own pixel, or of an input
        {
            enum Kind : uint8_t { Unknown, Const, Picture, Input } kind = Unknown;
            uint32_t bits = 0;
            bool operator==(const Comp& o) const { return kind == o.kind && kind != Unknown && bits == o.bits; }
        };
        using Value = std::vector<Comp>;
        struct Type
        {
            uint32_t              op = 0, size = 1, elem = 0;
            std::vector<uint32_t> members;
        };
        struct Pointer
        {
            uint32_t object = 0, offset = 0, type = 0;
            bool     known = true;
        };
        struct Function
        {
            size_t                               begin = 0;
            std::vector<uint32_t>                params;
            std::unordered_map<uint32_t, size_t> labels;
        };
        struct Variable
        {
            uint32_t type = 0, storage = 0, init = 0;
        };
        struct Run;
        enum class End { Returned, Killed, GaveUp };

        std::vector<uint32_t>                                   code;
        std::unordered_map<uint32_t, Type>                      types;
        std::unordered_map<uint32_t, Value>                     constants;
        std::unordered_map<uint32_t, Function>                  functions;
        std::unordered_map<uint32_t, Variable>                  globals;
        std::unordered_map<std::string, uint32_t>               entries;
        std::unordered_map<std::string, std::vector<uint32_t>>  interfaces;
        std::unordered_map<uint32_t, uint32_t>                  bindings, locations, builtIns, resultTypes;
        std::unordered_set<uint32_t>                            pictureBindings;

        uint32_t sizeOf(uint32_t type) const;
        struct Survey
        {
            std::set<std::pair<uint32_t, std::vector<uint32_t>>> seen;
        };
        bool     step(uint32_t& type, uint32_t index, uint32_t& offset) const;
        bool     evaluate(const uint32_t* o, std::unordered_map<uint32_t, Value>& values) const;
        void     survey(uint32_t function, const std::vector<uint32_t>& args, Survey& survey, Reads& r) const;
        End      call(Run& run, uint32_t function, const std::vector<Pointer>& args, Value& result, int depth) const;
        bool     screenCoordinates(const std::string& vertexEntry, uint32_t location) const;
    };
} // namespace vkBasalt

#endif // PASS_ANALYSIS_HPP_INCLUDED
