#version 450
layout(push_constant) uniform PC { float z; } pc;
layout(location = 0) out vec4 o;
void main() { o = vec4(0.0, 0.0, 0.0, 1.0); }
