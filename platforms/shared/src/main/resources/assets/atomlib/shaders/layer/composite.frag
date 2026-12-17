// SPDX-License-Identifier: Apache-2.0
#version 150 core
uniform sampler2D sourceImage;
uniform ivec2 origin;
uniform float opacity;
out vec4 color;
void main() {
    // The viewport may be clipped. The origin always refers to the whole source in GL coordinates.
    color = texelFetch(sourceImage, ivec2(gl_FragCoord.xy) - origin, 0) * opacity;
}
