#version 330
#extension GL_ARB_separate_shader_objects : require

// 1.4.0: 별 점을 그림(star.png) 대신 원형 가우스로 직접 계산 — 최근접 샘플링 때문에 하늘이 돌 때 별이 픽셀 경계를 넘으며 깜빡이던 것 고침.
// corner: 사각형 안 위치 0~1. 사각형 반 폭 = 별 반지름 r 의 2배 → 가운데에서 r 만큼 떨어지면 |p| = 0.5

#include <minecraft:dynamictransforms.glsl>

// 파이프라인이 Sampler0 을 묶으므로 남겨 둠 (값은 늘 1)
uniform sampler2D Sampler0;

layout(location = 0) in vec2 corner;
layout(location = 1) in vec4 starColor;
layout(location = 2) in vec3 fx;

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 u = (corner * 2.0 - 1.0) * 2.0 * fx.x; // 별 반지름 r 단위
    float d2 = dot(u, u); // (거리 / r)^2
    float keep = step(-1.0, texture(Sampler0, vec2(0.5)).a);
    float a = exp(-1.5 * d2);
    vec3 col = starColor.rgb;
    // 2.1.0-dev4 회절 스파이크 (반사 망원경 사경 지지대 4개 → 십자 빛줄기): 가는 줄이 바깥으로 갈수록 옅어짐
    if (fx.y > 0.0) {
        float sx = exp(-abs(u.y) * 2.2) * exp(-abs(u.x) / (2.2 + 6.0 * fx.y));
        float sy = exp(-abs(u.x) * 2.2) * exp(-abs(u.y) / (2.2 + 6.0 * fx.y));
        a = max(a, 0.55 * fx.y * max(sx, sy));
    }
    // 2.1.0-dev4 색수차 (값싼 굴절): 밝은 별 둘레 보랏빛 번짐
    if (fx.z > 0.0) {
        float halo = exp(-0.35 * d2) * 0.45 * fx.z;
        col = mix(col, vec3(0.62, 0.42, 1.0), clamp(halo / max(a + halo, 1e-3), 0.0, 0.8));
        a = max(a, halo);
    }
    a *= starColor.a * keep;
    if (a <= 0.002) {
        discard;
    }
    fragColor = vec4(col, min(a, 1.0));
}
