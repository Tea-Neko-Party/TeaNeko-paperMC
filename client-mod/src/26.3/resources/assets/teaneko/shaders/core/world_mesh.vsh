#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:light.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <minecraft:fog.glsl>

// 26.3 按位置与物品片元着色器对齐。静态顶点使用局部坐标，不随相机移动重新上传。
layout(location = 0) in vec3 Position;
layout(location = 6) in vec3 Normal;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 4) in ivec2 UV2;
layout(location = 3) in ivec2 UV1;

uniform sampler2D Sampler2;
uniform sampler2D Sampler1;

layout(location = 5) out vec2 texCoord0;
layout(location = 2) out vec4 vertexColor;
layout(location = 4) out vec4 overlayColor;
layout(location = 3) out vec4 lightMapColor;
layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;

void main() {
    vec4 eye = ModelViewMat * vec4(Position, 1.0);
    // 网格只做刚体变换。消去视角旋转，保留相机相对平移，横向视距不随俯仰改变。
    vec3 relative = transpose(mat3(ModelViewMat)) * eye.xyz;
    sphericalVertexDistance = fog_spherical_distance(relative);
    cylindricalVertexDistance = fog_cylindrical_distance(relative);
    gl_Position = ProjMat * eye;

    vec2 lights = minecraft_compute_light(Light0_Direction, Light1_Direction, Normal);
    vertexColor = minecraft_mix_light_separate(lights, Color);
    texCoord0 = UV0;
    overlayColor = texelFetch(Sampler1, UV1, 0);
    lightMapColor = sample_lightmap(Sampler2, UV2);
}
