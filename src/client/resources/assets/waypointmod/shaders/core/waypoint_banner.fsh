#version 330
#extension GL_ARB_separate_shader_objects : require

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 2) in vec3 lightColor;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 texel = texture(Sampler0, texCoord0);
    float alpha = texel.a * vertexColor.a;
    if (alpha == 0.0) {
        discard;
    }

    // Neutral pixels carry the chosen cloth color. Dyed thread and hardware keep their painted colors.
    bool tintable = texel.r == texel.g && texel.g == texel.b;
    vec3 rgb = tintable ? texel.rgb * vertexColor.rgb : texel.rgb;
    fragColor = vec4(rgb * lightColor, alpha) * ColorModulator;
}
