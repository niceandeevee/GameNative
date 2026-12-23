#include "pass_analysis.hpp"

#include <cmath>
#include <cstring>

#include <spirv.hpp>

namespace vkBasalt
{
    namespace
    {
        float asFloat(uint32_t v)
        {
            float f;
            std::memcpy(&f, &v, 4);
            return f;
        }
        uint32_t asBits(float f)
        {
            uint32_t v;
            std::memcpy(&v, &f, 4);
            return v;
        }
        std::string literal(const uint32_t* w, uint32_t words)
        {
            const char* s = reinterpret_cast<const char*>(w);
            return std::string(s, strnlen(s, words * 4));
        }
        constexpr int kMaxSteps = 100000;
        constexpr int kMaxDepth = 32;
    } // namespace

    struct PassAnalysis::Run
    {
        std::vector<Value>                    objects;
        std::unordered_map<uint32_t, Pointer> globals;
        uint32_t                              pictureInput = ~0u; // location whose xy is the pixel's own coordinate
        int                                   steps        = 0;
    };

    PassAnalysis::PassAnalysis(const std::vector<uint32_t>&                  spirv,
                               const std::unordered_map<uint32_t, uint32_t>& specValues,
                               const std::unordered_set<uint32_t>&           pictureBindings)
        : code(spirv), pictureBindings(pictureBindings)
    {
        Function*                              function = nullptr;
        std::unordered_map<uint32_t, uint32_t> specIds;
        for (size_t i = 5; i < code.size();)
        {
            const uint32_t* o = &code[i];
            const uint32_t  op = o[0] & 0xffff, n = o[0] >> 16;
            if (n == 0 || i + n > code.size())
            {
                entries.clear();
                return;
            }
            if (n > 2 && types.count(o[1])) // a result with a type (names and decorations come before any type)
                resultTypes[o[2]] = o[1];
            switch (op)
            {
                case spv::OpEntryPoint:
                {
                    const std::string name = literal(o + 3, n - 3);
                    entries[name]          = o[2];
                    for (uint32_t k = 3 + uint32_t(name.size() / 4 + 1); k < n; k++)
                        interfaces[name].push_back(o[k]);
                    break;
                }
                case spv::OpDecorate:
                    if (o[2] == spv::DecorationBinding)
                        bindings[o[1]] = o[3];
                    else if (o[2] == spv::DecorationLocation)
                        locations[o[1]] = o[3];
                    else if (o[2] == spv::DecorationBuiltIn)
                        builtIns[o[1]] = o[3];
                    else if (o[2] == spv::DecorationSpecId)
                        specIds[o[1]] = o[3];
                    break;
                case spv::OpTypeVoid: types[o[1]] = {op, 0}; break;
                case spv::OpTypeBool:
                case spv::OpTypeInt:
                case spv::OpTypeFloat:
                case spv::OpTypeImage:
                case spv::OpTypeSampledImage: types[o[1]] = {op, 1}; break;
                case spv::OpTypeVector:
                case spv::OpTypeMatrix: types[o[1]] = {op, sizeOf(o[2]) * o[3], o[2]}; break;
                case spv::OpTypeArray:
                {
                    const auto length = constants.find(o[3]);
                    types[o[1]]       = {op, length == constants.end() ? 0 : sizeOf(o[2]) * length->second[0].bits, o[2]};
                    break;
                }
                case spv::OpTypeStruct:
                {
                    Type t{op, 0, 0, std::vector<uint32_t>(o + 2, o + n)};
                    for (uint32_t member : t.members)
                        t.size += sizeOf(member);
                    types[o[1]] = t;
                    break;
                }
                case spv::OpTypePointer: types[o[1]] = {op, 1, o[3]}; break;
                case spv::OpConstantTrue:
                case spv::OpSpecConstantTrue:
                case spv::OpConstantFalse:
                case spv::OpSpecConstantFalse:
                case spv::OpConstant:
                case spv::OpSpecConstant:
                {
                    uint32_t   bits = op == spv::OpConstant || op == spv::OpSpecConstant ? o[3] : op == spv::OpConstantTrue || op == spv::OpSpecConstantTrue;
                    const auto specId = specIds.find(o[2]);
                    if (specId != specIds.end())
                        if (const auto set = specValues.find(specId->second); set != specValues.end())
                            bits = set->second;
                    constants[o[2]] = {{Comp::Const, bits}};
                    break;
                }
                case spv::OpConstantNull: constants[o[2]] = Value(sizeOf(o[1]), {Comp::Const, 0}); break;
                case spv::OpConstantComposite:
                case spv::OpSpecConstantComposite:
                {
                    Value v;
                    for (uint32_t k = 3; k < n; k++)
                        v.insert(v.end(), constants[o[k]].begin(), constants[o[k]].end());
                    v.resize(sizeOf(o[1]));
                    constants[o[2]] = v;
                    break;
                }
                case spv::OpVariable:
                    if (function == nullptr)
                        globals[o[2]] = {types[o[1]].elem, o[3], n > 4 ? o[4] : 0};
                    break;
                case spv::OpFunction:
                    function        = &functions[o[2]];
                    function->begin = i;
                    break;
                case spv::OpFunctionParameter: function->params.push_back(o[2]); break;
                case spv::OpLabel: function->labels[o[1]] = i; break;
                default: break;
            }
            i += n;
        }
    }

    uint32_t PassAnalysis::sizeOf(uint32_t type) const
    {
        const auto t = types.find(type);
        return t == types.end() ? 1 : t->second.size;
    }

    PassAnalysis::End PassAnalysis::call(Run& run, uint32_t id, const std::vector<Pointer>& args, Value& result, int depth) const
    {
        const auto fn = functions.find(id);
        if (fn == functions.end() || depth > kMaxDepth || args.size() != fn->second.params.size())
            return End::GaveUp;
        const Function& function = fn->second;

        std::unordered_map<uint32_t, Value>    values;
        std::unordered_map<uint32_t, Pointer>  pointers;
        std::unordered_map<uint32_t, uint32_t> images; // loaded sampler -> its binding
        for (size_t k = 0; k < args.size(); k++)
            pointers[function.params[k]] = args[k];

        auto value = [&](uint32_t v) -> const Value& {
            static const Value none(1);
            const auto         local = values.find(v);
            if (local != values.end())
                return local->second;
            const auto constant = constants.find(v);
            return constant != constants.end() ? constant->second : none;
        };
        auto at = [&](uint32_t v, size_t k) { const Value& a = value(v); return k < a.size() ? a[k] : Comp(); };
        auto pointer = [&](uint32_t v) {
            const auto local = pointers.find(v);
            if (local != pointers.end())
                return local->second;
            const auto global = run.globals.find(v);
            return global != run.globals.end() ? global->second : Pointer{0, 0, 0, false};
        };
        // where a composite index chain leads: the component offset, and the type found there
        auto step = [&](uint32_t& type, uint32_t index, uint32_t& offset) {
            const Type& t = types.at(type);
            if (t.op == spv::OpTypeStruct)
            {
                if (index >= t.members.size())
                    return false;
                for (uint32_t k = 0; k < index; k++)
                    offset += sizeOf(t.members[k]);
                type = t.members[index];
                return true;
            }
            if (t.elem == 0 || (index + 1) * sizeOf(t.elem) > t.size)
                return false;
            offset += index * sizeOf(t.elem);
            type = t.elem;
            return true;
        };

        uint32_t block = 0, previous = 0;
        for (size_t i = function.begin; i < code.size();)
        {
            if (++run.steps > kMaxSteps)
                return End::GaveUp;
            const uint32_t* o = &code[i];
            const uint32_t  op = o[0] & 0xffff, n = o[0] >> 16;
            auto            jump = [&](uint32_t label) {
                const auto to = function.labels.find(label);
                if (to == function.labels.end())
                    return false;
                i = to->second;
                return true;
            };
            // component-wise result from constant inputs only
            auto fold = [&](auto f) {
                Value v(sizeOf(o[1]));
                for (size_t k = 0; k < v.size(); k++)
                {
                    const Comp a = at(o[3], k), b = n > 4 ? at(o[4], k) : Comp{Comp::Const, 0};
                    if (a.kind == Comp::Const && b.kind == Comp::Const)
                        v[k] = {Comp::Const, uint32_t(f(a.bits, b.bits))};
                }
                values[o[2]] = std::move(v);
            };
            auto foldF = [&](auto f) { fold([&](uint32_t a, uint32_t b) { return asBits(f(asFloat(a), asFloat(b))); }); };
            auto testF = [&](auto f) { fold([&](uint32_t a, uint32_t b) { return uint32_t(f(asFloat(a), asFloat(b))); }); };

            switch (op)
            {
                case spv::OpLabel:
                    previous = block;
                    block    = o[1];
                    break;
                case spv::OpFunction:
                case spv::OpFunctionParameter:
                case spv::OpLine:
                case spv::OpNoLine:
                case spv::OpSelectionMerge:
                case spv::OpLoopMerge: break;
                case spv::OpVariable:
                {
                    const uint32_t type = types.at(o[1]).elem;
                    run.objects.push_back(n > 4 ? value(o[4]) : Value(sizeOf(type)));
                    run.objects.back().resize(sizeOf(type));
                    pointers[o[2]] = {uint32_t(run.objects.size() - 1), 0, type};
                    break;
                }
                case spv::OpAccessChain:
                {
                    Pointer p = pointer(o[3]);
                    for (uint32_t k = 4; p.known && k < n; k++)
                    {
                        const Comp index = at(o[k], 0);
                        p.known          = index.kind == Comp::Const && step(p.type, index.bits, p.offset);
                    }
                    // the object stays known, so that a store through an unknown index can spoil it
                    pointers[o[2]] = p;
                    break;
                }
                case spv::OpLoad:
                {
                    const auto global = globals.find(o[3]);
                    if (global != globals.end() && global->second.storage == spv::StorageClassUniformConstant)
                    {
                        const auto binding = bindings.find(o[3]);
                        images[o[2]]       = binding == bindings.end() ? ~0u : binding->second;
                        break;
                    }
                    const Pointer p = pointer(o[3]);
                    Value         v(sizeOf(o[1]));
                    if (p.known)
                        for (size_t k = 0; k < v.size() && p.offset + k < run.objects[p.object].size(); k++)
                            v[k] = run.objects[p.object][p.offset + k];
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpStore:
                {
                    const Pointer p = pointer(o[1]);
                    if (p.object == 0)
                        return End::GaveUp;
                    Value& object = run.objects[p.object];
                    if (!p.known)
                        object.assign(object.size(), Comp());
                    else
                        for (size_t k = 0; k < sizeOf(p.type) && p.offset + k < object.size(); k++)
                            object[p.offset + k] = at(o[2], k);
                    break;
                }
                case spv::OpFunctionCall:
                {
                    std::vector<Pointer> passed;
                    for (uint32_t k = 4; k < n; k++)
                    {
                        passed.push_back(pointer(o[k]));
                        if (passed.back().object == 0) // a sampler handed on: not followed
                            return End::GaveUp;
                    }
                    Value     returned;
                    const End end = call(run, o[3], passed, returned, depth + 1);
                    if (end != End::Returned)
                        return end;
                    returned.resize(sizeOf(o[1]));
                    values[o[2]] = std::move(returned);
                    break;
                }
                case spv::OpImageSampleImplicitLod:
                case spv::OpImageSampleExplicitLod:
                {
                    Value      v(4);
                    const auto image = images.find(o[3]);
                    const Comp x = at(o[4], 0), y = at(o[4], 1);
                    const bool plain = n == 5 || (n == 6 && o[5] == 0) || (n == 7 && o[5] == spv::ImageOperandsLodMask && at(o[6], 0) == Comp{Comp::Const, 0});
                    if (plain && image != images.end() && pictureBindings.count(image->second) && run.pictureInput != ~0u
                        && x == Comp{Comp::Input, run.pictureInput * 4} && y == Comp{Comp::Input, run.pictureInput * 4 + 1})
                        for (uint32_t k = 0; k < 4; k++)
                            v[k] = {Comp::Picture, k};
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpCompositeConstruct:
                {
                    Value v;
                    for (uint32_t k = 3; k < n; k++)
                        v.insert(v.end(), value(o[k]).begin(), value(o[k]).end());
                    v.resize(sizeOf(o[1]));
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpVectorShuffle:
                {
                    const size_t first = value(o[3]).size();
                    Value        v(sizeOf(o[1]));
                    for (size_t k = 0; k < v.size(); k++)
                        v[k] = o[5 + k] < first ? at(o[3], o[5 + k]) : at(o[4], o[5 + k] - first);
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpCompositeExtract:
                {
                    Value      v(sizeOf(o[1]));
                    const auto composite = resultTypes.find(o[3]);
                    uint32_t   offset    = 0;
                    if (composite != resultTypes.end())
                    {
                        uint32_t type = composite->second, k = 4;
                        while (k < n && step(type, o[k], offset))
                            k++;
                        if (k == n)
                            for (size_t c = 0; c < v.size(); c++)
                                v[c] = at(o[3], offset + c);
                    }
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpCompositeInsert:
                {
                    Value v = value(o[4]);
                    v.resize(sizeOf(o[1]));
                    const Value& part = value(o[3]);
                    uint32_t     type = o[1], offset = 0, k = 5;
                    while (k < n && step(type, o[k], offset))
                        k++;
                    if (k != n)
                        v.assign(v.size(), Comp());
                    else
                        for (size_t c = 0; c < part.size() && offset + c < v.size(); c++)
                            v[offset + c] = part[c];
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpSelect:
                {
                    Value      v(sizeOf(o[1]));
                    const bool one = value(o[3]).size() == 1;
                    for (size_t k = 0; k < v.size(); k++)
                    {
                        const Comp c = at(o[3], one ? 0 : k), a = at(o[4], k), b = at(o[5], k);
                        v[k] = c.kind == Comp::Const ? (c.bits ? a : b) : a == b ? a : Comp();
                    }
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpPhi:
                {
                    Value v(sizeOf(o[1]));
                    for (uint32_t k = 3; k + 1 < n; k += 2)
                        if (o[k + 1] == previous)
                            v = value(o[k]);
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpLogicalAnd:
                case spv::OpLogicalOr:
                {
                    const uint32_t settles = op == spv::OpLogicalOr; // one input with this value decides
                    Value          v(sizeOf(o[1]));
                    for (size_t k = 0; k < v.size(); k++)
                    {
                        const Comp a = at(o[3], k), b = at(o[4], k), s{Comp::Const, settles};
                        if (a == s || b == s)
                            v[k] = s;
                        else if (a.kind == Comp::Const && b.kind == Comp::Const)
                            v[k] = {Comp::Const, 1 - settles};
                    }
                    values[o[2]] = std::move(v);
                    break;
                }
                case spv::OpLogicalNot: fold([](uint32_t a, uint32_t) { return !a; }); break;
                case spv::OpLogicalEqual:
                case spv::OpIEqual: fold([](uint32_t a, uint32_t b) { return a == b; }); break;
                case spv::OpLogicalNotEqual:
                case spv::OpINotEqual: fold([](uint32_t a, uint32_t b) { return a != b; }); break;
                case spv::OpSLessThan: fold([](uint32_t a, uint32_t b) { return int32_t(a) < int32_t(b); }); break;
                case spv::OpSLessThanEqual: fold([](uint32_t a, uint32_t b) { return int32_t(a) <= int32_t(b); }); break;
                case spv::OpSGreaterThan: fold([](uint32_t a, uint32_t b) { return int32_t(a) > int32_t(b); }); break;
                case spv::OpSGreaterThanEqual: fold([](uint32_t a, uint32_t b) { return int32_t(a) >= int32_t(b); }); break;
                case spv::OpULessThan: fold([](uint32_t a, uint32_t b) { return a < b; }); break;
                case spv::OpULessThanEqual: fold([](uint32_t a, uint32_t b) { return a <= b; }); break;
                case spv::OpUGreaterThan: fold([](uint32_t a, uint32_t b) { return a > b; }); break;
                case spv::OpUGreaterThanEqual: fold([](uint32_t a, uint32_t b) { return a >= b; }); break;
                case spv::OpFOrdEqual: testF([](float a, float b) { return a == b; }); break;
                case spv::OpFOrdNotEqual: testF([](float a, float b) { return a < b || a > b; }); break;
                case spv::OpFOrdLessThan: testF([](float a, float b) { return a < b; }); break;
                case spv::OpFOrdLessThanEqual: testF([](float a, float b) { return a <= b; }); break;
                case spv::OpFOrdGreaterThan: testF([](float a, float b) { return a > b; }); break;
                case spv::OpFOrdGreaterThanEqual: testF([](float a, float b) { return a >= b; }); break;
                case spv::OpIAdd: fold([](uint32_t a, uint32_t b) { return a + b; }); break;
                case spv::OpISub: fold([](uint32_t a, uint32_t b) { return a - b; }); break;
                case spv::OpIMul: fold([](uint32_t a, uint32_t b) { return a * b; }); break;
                case spv::OpSNegate: fold([](uint32_t a, uint32_t) { return 0u - a; }); break;
                case spv::OpBitcast: fold([](uint32_t a, uint32_t) { return a; }); break;
                case spv::OpConvertSToF: fold([](uint32_t a, uint32_t) { return asBits(float(int32_t(a))); }); break;
                case spv::OpConvertUToF: fold([](uint32_t a, uint32_t) { return asBits(float(a)); }); break;
                case spv::OpFNegate: foldF([](float a, float) { return -a; }); break;
                case spv::OpFAdd: foldF([](float a, float b) { return a + b; }); break;
                case spv::OpFSub: foldF([](float a, float b) { return a - b; }); break;
                case spv::OpFMul: foldF([](float a, float b) { return a * b; }); break;
                case spv::OpFDiv: foldF([](float a, float b) { return a / b; }); break;
                case spv::OpBranch:
                    if (!jump(o[1]))
                        return End::GaveUp;
                    continue;
                case spv::OpBranchConditional:
                {
                    const Comp c = at(o[1], 0);
                    if (c.kind != Comp::Const || !jump(c.bits ? o[2] : o[3]))
                        return End::GaveUp;
                    continue;
                }
                case spv::OpReturn: return End::Returned;
                case spv::OpReturnValue: result = value(o[1]); return End::Returned;
                case spv::OpKill: return End::Killed;
                default:
                    // Every other instruction ReShade's compiler emits in a function has a result and no side
                    // effect, apart from the ones that end or switch a block, or write memory.
                    if (op == spv::OpSwitch || op == spv::OpUnreachable || op == spv::OpImageWrite || op == spv::OpCopyMemory
                        || op == spv::OpFunctionEnd || (op >= spv::OpAtomicLoad && op <= spv::OpAtomicXor) || n < 3)
                        return End::GaveUp;
                    values[o[2]] = Value(sizeOf(o[1]));
                    break;
            }
            i += n;
        }
        return End::GaveUp;
    }

    // Whether the vertex shader is the usual full-screen triangle whose output at `location` is the pixel's own
    // texture coordinate.
    bool PassAnalysis::screenCoordinates(const std::string& vertexEntry, uint32_t location) const
    {
        const auto entry = entries.find(vertexEntry);
        if (entry == entries.end())
            return false;
        float area[3][2] = {};
        for (uint32_t vertex = 0; vertex < 3; vertex++)
        {
            Run run;
            run.objects.emplace_back(); // object 0: no object
            Pointer position, coordinate;
            for (const auto& [id, variable] : globals)
            {
                if (variable.storage == spv::StorageClassUniformConstant || variable.storage == spv::StorageClassUniform)
                    continue;
                Value      v(sizeOf(variable.type));
                const auto builtIn = builtIns.find(id);
                if (variable.storage == spv::StorageClassInput && builtIn != builtIns.end() && builtIn->second == spv::BuiltInVertexIndex)
                    v.assign(1, {Comp::Const, vertex});
                else if (variable.init)
                    v = constants.at(variable.init);
                run.objects.push_back(v);
                run.globals[id] = {uint32_t(run.objects.size() - 1), 0, variable.type};
            }
            for (uint32_t id : interfaces.at(vertexEntry))
            {
                const auto variable = globals.find(id);
                if (variable == globals.end() || variable->second.storage != spv::StorageClassOutput)
                    continue;
                const auto builtIn = builtIns.find(id);
                const auto where   = locations.find(id);
                if (builtIn != builtIns.end() && builtIn->second == spv::BuiltInPosition)
                    position = run.globals[id];
                else if (where != locations.end() && where->second == location)
                    coordinate = run.globals[id];
            }
            Value none;
            if (position.object == 0 || coordinate.object == 0 || call(run, entry->second, {}, none, 0) != End::Returned)
                return false;
            const Value &p = run.objects[position.object], &c = run.objects[coordinate.object];
            if (p.size() != 4 || c.size() < 2)
                return false;
            for (int k = 0; k < 4; k++)
                if (p[k].kind != Comp::Const || (k < 2 && c[k].kind != Comp::Const))
                    return false;
            if (asFloat(p[3].bits) != 1.0f)
                return false;
            for (int k = 0; k < 2; k++)
            {
                area[vertex][k] = asFloat(c[k].bits);
                if (std::fabs(area[vertex][k] - (asFloat(p[k].bits) * 0.5f + 0.5f)) > 1e-6f)
                    return false;
            }
        }
        // the triangle must cover the unit square: its corners are (0,0), (2,0), (0,2) in some order
        bool found[3] = {};
        for (const auto& corner : area)
        {
            found[0] |= corner[0] == 0.0f && corner[1] == 0.0f;
            found[1] |= corner[0] == 2.0f && corner[1] == 0.0f;
            found[2] |= corner[0] == 0.0f && corner[1] == 2.0f;
        }
        return found[0] && found[1] && found[2];
    }

    PassKind PassAnalysis::kind(const std::string& vertexEntry, const std::string& fragmentEntry) const
    {
        const auto entry = entries.find(fragmentEntry);
        if (entry == entries.end())
            return PassKind::Normal;
        Run run;
        run.objects.emplace_back(); // object 0: no object
        Pointer               output;
        std::vector<uint32_t> outputs;
        for (const auto& [id, variable] : globals)
        {
            if (variable.storage == spv::StorageClassUniformConstant || variable.storage == spv::StorageClassUniform)
                continue;
            Value v(sizeOf(variable.type));
            if (variable.init)
                v = constants.at(variable.init);
            run.objects.push_back(v);
            run.globals[id] = {uint32_t(run.objects.size() - 1), 0, variable.type};
        }
        for (uint32_t id : interfaces.at(fragmentEntry))
        {
            const auto variable = globals.find(id);
            const auto where    = locations.find(id);
            if (variable == globals.end())
                continue;
            if (variable->second.storage == spv::StorageClassOutput)
            {
                outputs.push_back(run.globals[id].object);
                if (where != locations.end() && where->second == 0)
                    output = run.globals[id];
            }
            else if (variable->second.storage == spv::StorageClassInput && where != locations.end())
            {
                Value& v = run.objects[run.globals[id].object];
                for (uint32_t k = 0; k < v.size() && k < 4; k++)
                    v[k] = {Comp::Input, where->second * 4 + k};
                if (run.pictureInput == ~0u && v.size() == 2 && screenCoordinates(vertexEntry, where->second))
                    run.pictureInput = where->second;
            }
        }
        Value     none;
        const End end = call(run, entry->second, {}, none, 0);
        if (end == End::Killed)
            return PassKind::WritesNothing;
        if (end != End::Returned || output.object == 0)
            return PassKind::Normal;
        bool constant = true;
        for (uint32_t object : outputs)
            for (const Comp& c : run.objects[object])
                constant &= c.kind == Comp::Const;
        if (constant)
            return PassKind::WritesConstant;
        if (outputs.size() > 1)
            return PassKind::Normal;
        const Value& v = run.objects[output.object];
        for (uint32_t k = 0; k < 4; k++)
            if (v.size() != 4 || !(v[k] == Comp{Comp::Picture, k} || (k == 3 && v[k] == Comp{Comp::Const, asBits(1.0f)})))
                return PassKind::Normal;
        return PassKind::CopiesPicture;
    }

    PassAnalysis::Reads PassAnalysis::reads(const std::string& name) const
    {
        Reads                        r;
        std::unordered_set<uint32_t> seen;
        std::vector<uint32_t>        open;
        const auto                   entry = entries.find(name);
        if (entry == entries.end())
        {
            r.uniforms = true; // unknown: assume it depends on everything
            return r;
        }
        open.push_back(entry->second);
        while (!open.empty())
        {
            const uint32_t id = open.back();
            open.pop_back();
            const auto fn = functions.find(id);
            if (fn == functions.end() || !seen.insert(id).second)
                continue;
            for (size_t i = fn->second.begin; i < code.size(); i += code[i] >> 16)
            {
                const uint32_t* o  = &code[i];
                const uint32_t  op = o[0] & 0xffff;
                if (op == spv::OpFunctionEnd)
                    break;
                r.discards |= op == spv::OpKill;
                if (op == spv::OpFunctionCall)
                    open.push_back(o[3]);
                if (op != spv::OpLoad && op != spv::OpAccessChain && op != spv::OpFunctionCall)
                    continue;
                for (uint32_t k = 3; k < (o[0] >> 16); k++)
                {
                    const auto global = globals.find(o[k]);
                    if (global == globals.end())
                        continue;
                    if (global->second.storage == spv::StorageClassUniform)
                        r.uniforms = true;
                    else if (global->second.storage == spv::StorageClassUniformConstant && bindings.count(o[k]))
                        r.samplers.insert(bindings.at(o[k]));
                }
            }
        }
        return r;
    }
} // namespace vkBasalt
