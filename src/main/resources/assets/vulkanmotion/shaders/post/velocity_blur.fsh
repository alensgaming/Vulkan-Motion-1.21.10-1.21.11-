#version 150

uniform sampler2D DiffuseSampler;
uniform sampler2D VelocitySampler;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec4 color = texture(DiffuseSampler, texCoord);
    fragColor = color;
}