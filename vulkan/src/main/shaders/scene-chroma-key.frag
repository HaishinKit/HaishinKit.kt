#version 450
#extension GL_GOOGLE_include_directive : require
#include "scene-sampling.glsl"
layout(binding=0) uniform sampler2D tex;
layout(location=0) in vec2 texcoord;
layout(location=0) out vec4 color;

vec2 chroma(vec3 rgb) {
    float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    return vec2((rgb.b - luma) / 1.8556, (rgb.r - luma) / 1.5748);
}

void main() {
    vec4 source = sampleSource(tex, texcoord);
    vec3 key = state.parameters[0].xyz;
    float threshold = state.parameters[0].w;
    float softness = state.parameters[1].x;
    float difference = distance(chroma(source.rgb), chroma(key));
    float alpha = softness > 0.0
        ? smoothstep(threshold, threshold + max(softness, 0.001), difference)
        : (difference > threshold ? 1.0 : 0.0);
    // Scene layers use premultiplied-alpha blending.
    color = source * alpha;
}
