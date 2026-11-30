#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

layout(location = 0) in vec2 texCoord0;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 overlay = texture(Sampler0, texCoord0);
    vec4 host = texture(Sampler1, vec2(texCoord0.x, 1.0 - texCoord0.y));
    vec4 blur = texture(Sampler2, texCoord0);
    host.rgb = blur.rgb + host.rgb * (1.0 - blur.a);
    fragColor = overlay + host * (1.0 - overlay.a);
}
