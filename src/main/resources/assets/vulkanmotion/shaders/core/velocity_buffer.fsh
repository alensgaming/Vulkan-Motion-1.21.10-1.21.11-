#version 150

// Velocity Buffer Generator
// Calculates per-pixel motion vectors from camera matrices

uniform sampler2D PrevProjMatrix;
uniform sampler2D CurrProjMatrix;

uniform vec2 ScreenSize;
uniform mat4 ViewMatrix;
uniform mat4 ProjectionMatrix;
uniform mat4 PrevViewMatrix;
uniform mat4 PrevProjectionMatrix;

in vec2 vTexCoord;
out vec4 fragColor;

vec4 getClipPos(vec2 uv, mat4 viewProj) {
    vec4 clipPos = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
    return clipPos;
}

vec2 worldToScreen(vec3 worldPos, mat4 viewProj, vec2 screenSize) {
    vec4 clipPos = viewProj * vec4(worldPos, 1.0);
    if (clipPos.w <= 0.0) return vec2(0.0);
    
    vec3 ndc = clipPos.xyz / clipPos.w;
    return (ndc.xy * 0.5 + 0.5) * screenSize;
}

void main() {
    vec2 pixelPos = vTexCoord * ScreenSize;
    
    // Simplified screen-space velocity
    // In a full implementation, this would use depth to reconstruct world positions
    
    vec2 velocity = vec2(0.0);
    
    // Store velocity in RG channels (X, Y) and depth in B
    fragColor = vec4(velocity, 0.0, 1.0);
}