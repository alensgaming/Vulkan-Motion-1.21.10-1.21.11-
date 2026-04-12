#version 150

// Velocity-based Motion Blur Fragment Shader
// Implements ReBlur-style per-pixel motion blur with temporal accumulation

uniform sampler2D DiffuseSampler;
uniform sampler2D DepthSampler;
uniform sampler2D VelocitySampler;
uniform sampler2D HistorySampler;

uniform vec2 Velocity;
uniform float BlurStrength;
uniform float TemporalWeight;
uniform float EdgeThreshold;
uniform vec2 Resolution;
uniform float Time;

in vec2 vTexCoord;
out vec4 fragColor;

// Sample count for blur reconstruction
const int MAX_SAMPLES = 12;

// Calculate weights using Gaussian distribution
float gaussianWeight(float x, float sigma) {
    return exp(-(x * x) / (2.0 * sigma * sigma));
}

// Detect edges using depth buffer
float getDepthEdge(vec2 uv, float centerDepth) {
    vec2 texel = 1.0 / Resolution;
    float d00 = texture(DepthSampler, uv + vec2(-texel.x, -texel.y)).r;
    float d10 = texture(DepthSampler, uv + vec2(0.0, -texel.y)).r;
    float d20 = texture(DepthSampler, uv + vec2(texel.x, -texel.y)).r;
    float d01 = texture(DepthSampler, uv + vec2(-texel.x, 0.0)).r;
    float d21 = texture(DepthSampler, uv + vec2(texel.x, 0.0)).r;
    float d02 = texture(DepthSampler, uv + vec2(-texel.x, texel.y)).r;
    float d12 = texture(DepthSampler, uv + vec2(0.0, texel.y)).r;
    float d22 = texture(DepthSampler, uv + vec2(texel.x, texel.y)).r;
    
    float sobelX = d00 + 2.0*d01 + d02 - d20 - 2.0*d21 - d22;
    float sobelY = d00 + 2.0*d10 + d20 - d02 - 2.0*d12 - d22;
    
    return sqrt(sobelX * sobelX + sobelY * sobelY);
}

// Reproject UV from previous frame using velocity
vec2 reproject(vec2 uv, vec2 velocity) {
    return uv - velocity;
}

void main() {
    vec4 currentColor = texture(DiffuseSampler, vTexCoord);
    float depth = texture(DepthSampler, vTexCoord).r;
    vec2 velocity = texture(VelocitySampler, vTexCoord).xy;
    
    // Apply velocity scale and blur strength
    velocity *= BlurStrength * 20.0;
    
    float velocityLength = length(velocity);
    
    // No motion - return current frame
    if (velocityLength < 0.0001 || BlurStrength < 0.01) {
        // Try temporal accumulation if available
        vec2 historyUV = reproject(vTexCoord, velocity);
        if (historyUV.x > 0.0 && historyUV.x < 1.0 && 
            historyUV.y > 0.0 && historyUV.y < 1.0) {
            vec4 historyColor = texture(HistorySampler, historyUV);
            float edge = getDepthEdge(vTexCoord, depth);
            
            // Ghosting prevention using edge-aware clamping
            if (edge > EdgeThreshold) {
                fragColor = currentColor;
            } else {
                float blend = TemporalWeight * (1.0 - edge / EdgeThreshold);
                blend = clamp(blend, 0.0, 0.5);
                fragColor = mix(currentColor, historyColor, blend);
            }
        } else {
            fragColor = currentColor;
        }
        return;
    }
    
    // Normalize velocity direction
    vec2 velDir = velocity / velocityLength;
    
    // Edge-aware clamping
    float edge = getDepthEdge(vTexCoord, depth);
    float maxSamples = MAX_SAMPLES;
    
    // Reduce samples near edges to prevent halos
    if (edge > EdgeThreshold * 0.5) {
        maxSamples = 4.0;
    } else if (edge > EdgeThreshold * 0.25) {
        maxSamples = 8.0;
    }
    
    // Velocity-based blur with adaptive samples
    vec4 blurredColor = vec4(0.0);
    float totalWeight = 0.0;
    
    int samples = int(maxSamples);
    float sampleStep = 1.0 / float(samples);
    
    for (int i = 0; i < MAX_SAMPLES; i++) {
        if (i >= samples) break;
        
        // Jittered sampling to avoid banding
        float t = (float(i) - float(samples - 1) * 0.5) * sampleStep;
        float jitter = fract(sin(dot(vTexCoord + vec2(float(i) * 0.1, Time), vec2(12.9898, 78.233))) * 0.5 - 0.25;
        t += jitter * sampleStep * 0.5;
        
        vec2 sampleUV = vTexCoord + velDir * t * velocityLength;
        
        // Clamp to screen bounds
        sampleUV = clamp(sampleUV, vec2(0.001), vec2(0.999));
        
        // Check depth continuity
        float sampleDepth = texture(DepthSampler, sampleUV).r;
        float depthDiff = abs(depth - sampleDepth);
        
        // Weight based on velocity position and depth continuity
        float weight = gaussianWeight(t * 2.0, 0.5);
        if (depthDiff > 0.0001) {
            weight *= 0.1; // Reduce weight for disoccluded pixels
        }
        
        blurredColor += texture(DiffuseSampler, sampleUV) * weight;
        totalWeight += weight;
    }
    
    if (totalWeight > 0.001) {
        blurredColor /= totalWeight;
    } else {
        blurredColor = currentColor;
    }
    
    // Blend with temporal history
    vec2 historyUV = reproject(vTexCoord, velocity);
    if (historyUV.x > 0.0 && historyUV.x < 1.0 && 
        historyUV.y > 0.0 && historyUV.y < 1.0) {
        vec4 historyColor = texture(HistorySampler, historyUV);
        
        // Clamp history to prevent ghosting
        vec3 minColor = min(blurredColor.rgb, currentColor.rgb);
        vec3 maxColor = max(blurredColor.rgb, currentColor.rgb);
        historyColor.rgb = clamp(historyColor.rgb, minColor * 0.5, maxColor * 1.5);
        
        float temporalBlend = TemporalWeight * (1.0 - edge / EdgeThreshold);
        temporalBlend = clamp(temporalBlend, 0.0, 0.4);
        
        blurredColor = mix(blurredColor, historyColor, temporalBlend);
    }
    
    // Final blend with current frame based on motion
    float motionBlend = clamp(velocityLength * 2.0, 0.0, 1.0) * BlurStrength;
    fragColor = mix(currentColor, blurredColor, motionBlend);
}