#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:light.glsl>
#moj_import <minecraft:sample_lightmap.glsl>
#moj_import <minecraft:fog.glsl>

// 与物品片元着色器共享输入输出布局。静态顶点使用局部坐标，不随相机移动重新上传。
in vec3 Position;
in vec3 Normal;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;
in ivec2 UV1;

uniform sampler2D Sampler2;
uniform sampler2D Sampler1;

out vec2 texCoord0;
out vec4 vertexColor;
out vec4 overlayColor;
out vec4 lightMapColor;
out float sphericalVertexDistance;
out float cylindricalVertexDistance;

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
