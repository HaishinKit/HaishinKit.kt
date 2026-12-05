precision mediump float;
varying vec2 vTexcoord;
uniform sampler2D uTexture;
uniform float keyRed;
uniform float keyGreen;
uniform float keyBlue;
uniform float threshold;
uniform float softness;

vec2 chroma(vec3 rgb) {
    float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    return vec2((rgb.b - luma) / 1.8556, (rgb.r - luma) / 1.5748);
}

void main() {
    vec4 source = texture2D(uTexture, vTexcoord);
    vec3 key = vec3(keyRed, keyGreen, keyBlue);
    float difference = distance(chroma(source.rgb), chroma(key));
    float alpha = softness > 0.0
        ? smoothstep(threshold, threshold + max(softness, 0.001), difference)
        : (difference > threshold ? 1.0 : 0.0);
    gl_FragColor = vec4(source.rgb, source.a * alpha);
}
