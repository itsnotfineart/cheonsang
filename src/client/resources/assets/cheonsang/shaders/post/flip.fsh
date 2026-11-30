#version 330
#extension GL_ARB_separate_shader_objects : require

// 2.1.0-dev5 망원경 상 방향: Flip.x = 좌우 반전 (굴절 + 천정 프리즘), Flip.y = 상하 반전 (x·y 둘 다 = 180° 회전, 반사)
uniform sampler2D InSampler;

layout(location = 0) in vec2 texCoord;

layout(std140) uniform FlipConfig {
    vec2 Flip;
};

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 tc = mix(texCoord, vec2(1.0) - texCoord, Flip);
    fragColor = vec4(texture(InSampler, tc).rgb, 1.0);
}
