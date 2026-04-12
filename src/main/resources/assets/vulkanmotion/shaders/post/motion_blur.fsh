#version 150

uniform sampler2D DiffuseSampler;

in vec2 texCoord;
out vec4 fragColor;

uniform vec2 Velocity;
uniform float BlurStrength;

void main() {
    vec2 vel = Velocity * BlurStrength;
    
    if (length(vel) < 0.001) {
        fragColor = texture(DiffuseSampler, texCoord);
        return;
    }
    
    vec4 color = vec4(0.0);
    float total = 0.0;
    
    const int samples = 8;
    for (int i = -samples; i <= samples; i++) {
        float t = float(i) / float(samples);
        vec2 offset = vel * t;
        float weight = 1.0 - abs(t);
        color += texture(DiffuseSampler, texCoord + offset) * weight;
        total += weight;
    }
    
    fragColor = color / total;
}