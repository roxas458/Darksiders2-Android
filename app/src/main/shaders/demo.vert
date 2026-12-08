#version 450
layout(location=0) out vec3 color;
layout(push_constant) uniform Params { float angle; float aspect; } p;
const vec3 positions[3] = vec3[3](vec3(0,-0.65,0),vec3(-0.65,0.55,0),vec3(0.65,0.55,0));
const vec3 colors[3] = vec3[3](vec3(1,0.25,0.1),vec3(0.15,0.75,1),vec3(0.8,0.95,0.25));
void main() {
    vec3 v=positions[gl_VertexIndex];
    float c=cos(p.angle), s=sin(p.angle);
    vec3 q=vec3(c*v.x,sin(p.angle*0.35)*v.x*0.2+v.y,-s*v.x);
    float w=1.5+q.z;
    gl_Position=vec4(q.x/max(p.aspect,0.01),q.y,0.5*w,w);
    color=colors[gl_VertexIndex];
}
