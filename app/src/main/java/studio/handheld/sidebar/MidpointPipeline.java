package studio.handheld.sidebar;

import android.content.Context;
import java.nio.ByteBuffer;
import static android.opengl.GLES30.*;
import static studio.handheld.sidebar.HtpInterpolator.*;

/**
 * Single GL-owner, two capture textures, one midpoint. No queue of stale frames. HYBRID uses the
 * expected HTP displacement before warping full-size RGB on the GPU. NPU synthesizes both RGB and
 * four higher resolution luma phases.
 */
final class MidpointPipeline implements AutoCloseable {
    private final int[] ids = new int[7], fbos = new int[7];
    private final UpscaleRenderer gl;
    private final int width, height;
    private final InterpolationAdapter.Engine engine;
    private int compose, correlate, align, local;
    private int index;
    private long previous;
    final String mode;

    // Coarse camera alignment only. Robust, capped photometric loss over a
    // jittered grid. One candidate is one half-displacement at 1080p. Objects
    // moving independently are left to the per-pixel HTP matcher.
    private static final int X = 20, Y = 12, CW = 2 * X + 1, CH = 2 * Y + 1;
    private final ByteBuffer scores = ByteBuffer.allocateDirect(CW * CH * 4);
    private float dx, dy;
    private static final String SCORE =
            UpscaleRenderer.HEADER
                    + """
                    uniform highp sampler2D nextImage;
                    void main(){
                        vec2 shift=(floor(gl_FragCoord.xy)-vec2(20.,12.))/vec2(1920.,1080.);
                        float cost=0.;
                        for(int i=0;i<384;i++){
                            vec2 p=.04+.92*fract(vec2(.754877666,.569840296)*(float(i)+.5));
                            vec3 d=abs(textureLod(ps0,p-shift,0.).rgb-textureLod(nextImage,p+shift,0.).rgb);
                            cost+=min(dot(d,vec3(.25,.5,.25)),.22);
                        }
                        float value=floor(cost*700.);
                        outColor=vec4(floor(value/256.),mod(value,256.),0.,255.)/255.;
                    }
                    """;
    // The dominant camera vector may be wrong on characters or scrolling
    // menus. Refine only tiles that disagree. Try independent axial/diagonal
    // motion first; search a local 2D neighborhood for the best candidate.
    private static final String LOCAL =
            UpscaleRenderer.HEADER
                    + """
                    uniform highp sampler2D nextImage;
                    uniform vec2 shift;
                    float score(vec2 d){
                        float sum=0.;
                        vec2 center=in_TEXCOORD0.xy;
                        for(int j=0;j<16;j++){
                            vec2 seed=fract(vec2(.754877666,.569840296)*(float(j)+.5));
                            vec2 p=center+(seed-.5)*vec2(45./1920.,45./1080.);
                            vec3 err=abs(textureLod(ps0,p-d,0.).rgb-textureLod(nextImage,p+d,0.).rgb);
                            sum+=min(dot(err,vec3(.25,.5,.25)),.30);
                        }
                        return sum;
                    }
                    const vec2 size=vec2(1920.,1080.);
                    void trial(vec2 d,inout vec2 best,inout float value){
                        float err=score(d/size);
                        if(err<value){value=err;best=d;}
                    }
                    void main(){
                        vec2 best=shift*size;
                        float baseline=score(shift);
                        float value=baseline;
                        if(baseline>.08){
                            trial(vec2(0.),best,value);
                            for(int j=2;j<=20;j+=2){
                                float r=float(j);
                                trial(vec2(r,0),best,value);
                                trial(vec2(-r,0),best,value);
                                if(j<=12){
                                    trial(vec2(0,r),best,value);
                                    trial(vec2(0,-r),best,value);
                                }
                                if(j%4==0 && j<=12){
                                    trial(vec2(r,r),best,value);
                                    trial(vec2(-r,-r),best,value);
                                    trial(vec2(-r,r),best,value);
                                    trial(vec2(r,-r),best,value);
                                }
                            }
                            vec2 anchor=best;
                            for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++)
                                trial(anchor+vec2(x,y),best,value);
                            if(value>.48*baseline||value>.54)best=shift*size;
                        }
                        outColor=vec4((best+32.)/255.,0.,1.);
                    }
                    """;
    private static final String VECTOR =
            """
            uniform highp sampler2D localFlow;
            vec2 offset(vec2 uv){
                ivec2 dims=textureSize(localFlow,0);
                ivec2 at=clamp(ivec2(uv*vec2(dims)),ivec2(0),dims-1);
                return (texelFetch(localFlow,at,0).xy*255.-32.)/vec2(1920.,1080.);
            }
            """;
    private static final String ALIGN =
            UpscaleRenderer.HEADER
                    + VECTOR
                    + """
                    uniform highp sampler2D nextImage;
                    void main(){
                        vec2 uv=in_TEXCOORD0.xy*vec2(1.,2.);
                        vec2 d=offset(fract(uv));
                        outColor=uv.y>=1.?textureLod(nextImage,uv-vec2(0,1)+d,0.):textureLod(ps0,uv-d,0.);
                    }
                    """;
    private static final String FRAGMENT =
            VECTOR
                    + """
                    uniform highp sampler2D nextImage;
                    uniform highp sampler2D field;
                    float diff(vec2 uv){
                        vec3 a=abs(texture(ps0,uv).rgb-texture(nextImage,uv).rgb);
                        return max(max(a.r,a.g),a.b);
                    }
                    void main(){
                        vec2 uv=in_TEXCOORD0.xy;
                        vec2 flow=offset(uv);
                        vec2 stepSize=1./vec2(textureSize(ps0,0));
                        vec3 a=texture(ps0,uv).rgb;
                        vec3 b=texture(nextImage,uv).rgb;
                        #ifdef HYBRID
                            vec2 motion=(texture(field,uv).rg*255.-128.)/60.;
                            vec2 delta=flow+motion/vec2(textureSize(field,0));
                            vec3 rgb=.5*(texture(ps0,uv-delta).rgb+texture(nextImage,uv+delta).rgb);
                        #else
                            ivec2 grid=ivec2(textureSize(field,0).x/2,textureSize(field,0).y);
                            vec2 pos=uv*vec2(grid);
                            ivec2 at=ivec2(pos)*ivec2(2,1);
                            vec4 phases=texelFetch(field,at+ivec2(1,0),0);
                            ivec2 sub=ivec2(fract(pos)*2.);
                            float residual=phases[sub.y*2+sub.x]-128./255.;
                            // Keep matched high-frequency texture above the model grid's
                            // Nyquist limit. When either endpoint disagrees use only HTP.
                            vec3 base=texelFetch(field,at,0).rgb;
                            vec3 src=texture(ps0,uv-flow).rgb;
                            vec3 other=texture(nextImage,uv+flow).rgb;
                            vec2 low=(vec2(at.x/2,at.y)+.5)/vec2(grid);
                            vec3 pooled=texture(ps0,low-flow).rgb;
                            vec3 e=max(abs(src-other),abs(pooled-base));
                            float trust=1.-smoothstep(.014,.07,max(max(e.r,e.g),e.b));
                            vec3 rgb=base+mix(vec3(residual),src-pooled,trust);
                        #endif
                        // Safeguard stable UI in full resolution. Check the neighborhood
                        // too: the same flat color on either side can hide moving objects.
                        vec2 s=stepSize*2.;
                        float center=diff(uv);
                        float near=max(max(diff(uv+vec2(s.x,0)),diff(uv-vec2(s.x,0))),
                                       max(diff(uv+vec2(0,s.y)),diff(uv-vec2(0,s.y))));
                        float wide=max(diff(uv+flow),diff(uv-flow));
                        float changed=max(center,max(near,wide*.5));
                        outColor=vec4(mix(.5*(a+b),rgb,smoothstep(.008,.045,changed)),1.);
                    }
                    """;

    MidpointPipeline(Context app, UpscaleRenderer gl, String mode, int w, int h) throws Exception {
        this.gl = gl;
        this.mode = mode;
        width = w;
        height = h;
        boolean hybrid = mode.equals("HYBRID");
        engine = FrameCompute.open(app, hybrid);
        try {
            glGenTextures(ids.length, ids, 0);
            glGenFramebuffers(fbos.length, fbos, 0);
            allocate(0, w, h);
            allocate(1, w, h);
            allocate(2, W, 2 * H);
            allocate(3, hybrid ? W : W * 2, H);
            allocate(4, w, h);
            allocate(5, CW, CH);
            allocate(6, 48, 27);
            local = UpscaleRenderer.program(LOCAL);
            correlate = UpscaleRenderer.program(SCORE);
            align = UpscaleRenderer.program(ALIGN);
            compose =
                    UpscaleRenderer.program(
                            UpscaleRenderer.HEADER
                                    + (hybrid ? "#define HYBRID 1\n" : "")
                                    + FRAGMENT);
            UpscaleRenderer.check("补帧纹理");
        } catch (Throwable t) {
            close();
            throw t;
        }
    }

    private void allocate(int i, int w, int h) {
        glBindTexture(GL_TEXTURE_2D, ids[i]);
        UpscaleRenderer.parameters(GL_TEXTURE_2D);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);
        glBindFramebuffer(GL_FRAMEBUFFER, fbos[i]);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, ids[i], 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
            throw new IllegalStateException("补帧 FBO");
    }

    interface Output {
        void send(int texture, long originalNs, long desiredNs);
    }

    private android.os.Handler owner;
    private Runnable pending;

    private void cancel() {
        if (pending != null) {
            owner.removeCallbacks(pending);
            pending = null;
        }
    }

    void reset() {
        cancel();
        previous = 0;
    }

    // Future EGL timestamps alone do not prevent an asynchronous consumer from
    // replacing an earlier buffer. Send the original before inference and hold
    // one midpoint until half the source interval. Never queue a missed pair.
    void submit(android.os.Handler handler, boolean scaled, long ts, Output sink) throws Exception {
        cancel();
        long delta = ts - previous;
        long begin = System.nanoTime();
        if (previous != 0 && delta > 0 && delta <= 150_000_000L)
            sink.send(latest(), previous, begin);
        int id = midpoint(scaled, ts);
        if (id == 0) return;
        long target = begin + Math.min(50_000_000L, delta / 2);
        owner = handler;
        pending =
                () -> {
                    pending = null;
                    sink.send(id, 0, Math.max(target, System.nanoTime()));
                };
        owner.postDelayed(pending, Math.max(0, (target - System.nanoTime()) / 1_000_000L));
    }

    int latest() {
        return ids[index];
    }

    long prior() {
        return previous;
    }

    int midpoint(boolean scaled, long ts) throws Exception {
        long start = System.nanoTime();
        index = 1 - index;
        gl.copySource(fbos[index], width, height, scaled);
        long interval = ts - previous;
        previous = ts;
        if (interval <= 0 || interval > 150_000_000L) return 0;
        estimate();
        // At 60 Hz the midpoint has ~8 ms. Preserve the fast path and
        // bypass local tiles when the input cadence is that high.
        if (interval < 24000000L) {
            glBindFramebuffer(GL_FRAMEBUFFER, fbos[6]);
            glClearColor((dx * 1920f + 32f) / 255f, (dy * 1080f + 32f) / 255f, 0f, 1f);
            glClear(GL_COLOR_BUFFER_BIT);
        } else {
            glUseProgram(local);
            glUniform2f(glGetUniformLocation(local, "shift"), dx, dy);
            bindNext(local);
            gl.pass(local, GL_TEXTURE_2D, ids[1 - index], fbos[6], 48, 27);
        }
        glActiveTexture(GL_TEXTURE3);
        glBindTexture(GL_TEXTURE_2D, ids[6]);
        glUseProgram(align);
        glUniform1i(glGetUniformLocation(align, "localFlow"), 3);
        bindNext(align);
        gl.pass(align, GL_TEXTURE_2D, ids[1 - index], fbos[2], W, H * 2);
        ByteBuffer pair = engine.pair();
        if (pair != null) {
            glReadPixels(0, 0, W, H * 2, GL_RGBA, GL_UNSIGNED_BYTE, pair);
        } else {
            for (int i = 0; i < 2; i++)
                glReadPixels(0, i * H, W, H, GL_RGBA, GL_UNSIGNED_BYTE, engine.image(i));
        }
        UpscaleRenderer.check("补帧输入");
        double ms = engine.run(1);
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D, ids[3]);
        glTexSubImage2D(
                GL_TEXTURE_2D,
                0,
                0,
                0,
                mode.equals("HYBRID") ? W : W * 2,
                H,
                GL_RGBA,
                GL_UNSIGNED_BYTE,
                engine.result());
        glUseProgram(compose);
        glUniform1i(glGetUniformLocation(compose, "localFlow"), 3);
        glUniform1i(glGetUniformLocation(compose, "field"), 2);
        bindNext(compose);
        gl.pass(compose, GL_TEXTURE_2D, ids[1 - index], fbos[4], width, height);
        UpscaleRenderer.check("补帧合成");
        FrameCompute.inferenceMs = ms;
        FrameGeneration.processingMs = (System.nanoTime() - start) * 1e-6;
        return ids[4];
    }

    private void bindNext(int program) {
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, ids[index]);
        glUniform1i(glGetUniformLocation(program, "nextImage"), 1);
    }

    private void estimate() {
        glUseProgram(correlate);
        bindNext(correlate);
        gl.pass(correlate, GL_TEXTURE_2D, ids[1 - index], fbos[5], CW, CH);
        glReadPixels(0, 0, CW, CH, GL_RGBA, GL_UNSIGNED_BYTE, scores);
        int best = Integer.MAX_VALUE, zero = 0, x = 0, y = 0;
        for (int i = 0; i < CW * CH; i++) {
            int cost = (scores.get(i * 4) & 255) * 256 + (scores.get(i * 4 + 1) & 255);
            if (i == Y * CW + X) zero = cost;
            if (cost < best) {
                best = cost;
                x = i % CW - X;
                y = i / CW - Y;
            }
        }
        // Ambiguous match, flat frame or a cut: don't invent a pan.
        if (best * 5 + 120 >= zero * 4 || best > 25500) {
            x = y = 0;
        }
        dx = x / 1920f;
        dy = y / 1080f;
    }

    public void close() {
        cancel();
        if (compose != 0) glDeleteProgram(compose);
        if (correlate != 0) glDeleteProgram(correlate);
        if (local != 0) glDeleteProgram(local);
        if (align != 0) glDeleteProgram(align);
        glDeleteTextures(ids.length, ids, 0);
        glDeleteFramebuffers(fbos.length, fbos, 0);
        engine.close();
    }
}
