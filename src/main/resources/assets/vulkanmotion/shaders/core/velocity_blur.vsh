#version 150

in vec2 Position;
in vec2 texCoord;

out vec2 vTexCoord;

void main() {
    vTexCoord = texCoord;
    gl_Position = vec4(Position, 0.0, 1.0);
}