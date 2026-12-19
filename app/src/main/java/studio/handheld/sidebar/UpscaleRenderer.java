package studio.handheld.sidebar;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.Handler;
import android.view.Surface;
import static android.opengl.GLES30.*;

/**
 * EGL owns every GL object on the worker thread. Official algorithm headers are compiled unchanged;
 * wrappers supply Android textures and viewport constants.
 */
final class UpscaleRenderer implements AutoCloseable {
    private EGLConfig config;
    private EGLDisplay egl;
    private EGLContext context;
    private EGLSurface window;
    SurfaceTexture texture;
    Surface input;
    private final int[] textures = new int[4], fbos = new int[3], queries = new int[4];
    private final boolean[] pending = new boolean[4];
    private int queryIndex;
    private int oes, bilinear, easu, rcas, sgsr;
    private boolean timer;
    private boolean scaleBuffers, easuBuffer;
    private int iw, ih;
    private final int ow, oh;
    private final float[] matrix = new float[16];
    double gpuMs = -1;
    String diagnostic;
    // Diagnostic baseline only. Never advertised as SGSR or FSR.
    volatile boolean baseline;
    private static final String VERTEX =
            "#version 310 es\n"
                + "precision highp float;layout(location=0) out highp vec4 in_TEXCOORD0;void"
                + " main(){vec2"
                + " p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);in_TEXCOORD0=vec4(p,0,1);gl_Position=vec4(p*2.-1.,0,1);}";
    static final String HEADER =
            "#version 310 es\n"
                + "precision highp float;precision highp int;layout(location=0) in highp vec4"
                + " in_TEXCOORD0;layout(location=0) out vec4 outColor;uniform sampler2D ps0;uniform"
                + " vec2 inputSize;uniform vec2 outputSize;uniform float sharpness;\n";

    UpscaleRenderer(Context app, int outputW, int outputH, Handler handler, Runnable frame)
            throws Exception {
        iw = outputW;
        ih = outputH;
        ow = outputW;
        oh = outputH;
        try {
            egl = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] v = new int[2];
            if (!EGL14.eglInitialize(egl, v, 0, v, 1)) throw new IllegalStateException("EGL 初始化失败");
            EGLConfig[] config = new EGLConfig[1];
            int[] count = new int[1];
            EGL14.eglChooseConfig(
                    egl,
                    new int[] {
                        EGL14.EGL_RENDERABLE_TYPE,
                        0x40,
                        EGL14.EGL_SURFACE_TYPE,
                        EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT,
                        0x3142,
                        1,
                        EGL14.EGL_RED_SIZE,
                        8,
                        EGL14.EGL_GREEN_SIZE,
                        8,
                        EGL14.EGL_BLUE_SIZE,
                        8,
                        EGL14.EGL_ALPHA_SIZE,
                        8,
                        EGL14.EGL_NONE
                    },
                    0,
                    config,
                    0,
                    1,
                    count,
                    0);
            if (count[0] == 0) throw new IllegalStateException("设备不支持 GLES3 EGL");
            context =
                    EGL14.eglCreateContext(
                            egl,
                            config[0],
                            EGL14.EGL_NO_CONTEXT,
                            new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE},
                            0);
            this.config = config[0];
            window =
                    EGL14.eglCreatePbufferSurface(
                            egl,
                            config[0],
                            new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE},
                            0);
            if (!EGL14.eglMakeCurrent(egl, window, window, context))
                throw new IllegalStateException("EGL 输出绑定失败");
            EGL14.eglSwapInterval(egl, 1);
            String extensions = glGetString(GL_EXTENSIONS);
            timer = extensions != null && extensions.contains("GL_EXT_disjoint_timer_query");
            diagnostic =
                    glGetString(GL_RENDERER)
                            + " / "
                            + glGetString(GL_VERSION)
                            + " / timer="
                            + timer;
            glGenTextures(4, textures, 0);
            glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textures[0]);
            parameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES);
            texture = new SurfaceTexture(textures[0]);
            texture.setDefaultBufferSize(iw, ih);
            texture.setOnFrameAvailableListener(t -> frame.run(), handler);
            input = new Surface(texture);
            glGenFramebuffers(3, fbos, 0);
            oes =
                    program(
                            "#version 310 es\n"
                                + "#extension GL_OES_EGL_image_external_essl3 : require\n"
                                + "precision highp float;layout(location=0) in highp vec4"
                                + " in_TEXCOORD0;layout(location=0) out vec4 outColor;uniform"
                                + " samplerExternalOES ps0;uniform mat4 transform;void"
                                + " main(){outColor=texture(ps0,(transform*in_TEXCOORD0).xy);}");
            bilinear =
                    program(
                            HEADER
                                    + "void main(){outColor=vec4(texture(ps0,in_TEXCOORD0.xy).rgb,1);}");
            check("初始化");
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    // Compile vendor passes only on first upscale use. Recording and frame generation
    // require only the OES copy and can run without any vendor shader.
    void prepareUpscale(Context app) throws Exception {
        if (!scaleBuffers) {
            allocate(1, iw, ih);
            allocate(3, ow, oh);
            scaleBuffers = true;
        }
        if (sgsr != 0) return;
        String amd = "#define A_GPU 1\n#define A_GLSL 1\n" + asset(app, "vendor/ffx_a.h");
        String fsr =
                asset(app, "vendor/ffx_fsr1.h")
                        .replace("con3[2]=con3[3]=0;", "con3[2]=con3[3]=0u;")
                        .replace("con[2]=0;", "con[2]=0u;")
                        .replace("con[3]=0;", "con[3]=0u;");
        easu =
                program(
                        HEADER
                                + amd
                                + "\n#define FSR_EASU_F 1\n"
                                + fsr
                                + "\n"
                                + "vec4 FsrEasuRF(vec2 p){return textureGather(ps0,p,0);}vec4"
                                + " FsrEasuGF(vec2 p){return textureGather(ps0,p,1);}vec4"
                                + " FsrEasuBF(vec2 p){return textureGather(ps0,p,2);}void"
                                + " main(){uvec4"
                                + " a,b,c,d;FsrEasuCon(a,b,c,d,inputSize.x,inputSize.y,inputSize.x,inputSize.y,outputSize.x,outputSize.y);vec3"
                                + " rgb;FsrEasuF(rgb,uvec2(gl_FragCoord.xy),a,b,c,d);outColor=vec4(rgb,1);}");
        rcas =
                program(
                        HEADER
                                + amd
                                + "\n#define FSR_RCAS_F 1\n"
                                + fsr
                                + "\n"
                                + "vec4 FsrRcasLoadF(ivec2 p){return"
                                + " texelFetch(ps0,clamp(p,ivec2(0),textureSize(ps0,0)-1),0);}void"
                                + " FsrRcasInputF(inout float r,inout float g,inout float b){}void"
                                + " main(){uvec4"
                                + " c;FsrRcasCon(c,0.);c.x=floatBitsToUint(sharpness);vec3"
                                + " rgb;FsrRcasF(rgb.r,rgb.g,rgb.b,uvec2(gl_FragCoord.xy),c);outColor=vec4(rgb,1);}");
        String s =
                asset(app, "vendor/sgsr1.frag")
                        .replace("#version 300 es", "#version 310 es")
                        .replace("precision mediump float;", "precision highp float;")
                        .replace(
                                "#define EdgeSharpness 2.0",
                                "uniform float sharpness;\n"
                                    + "#define EdgeSharpness (1.0 + sharpness)");
        sgsr = program(s);
        if (timer) glGenQueries(queries.length, queries, 0);
        check("初始化");
    }

    private static String asset(Context c, String name) throws Exception {
        try (java.io.InputStream in =
                new java.io.FileInputStream(
                        new java.io.File(
                                EngineLoader.pack(
                                        c, studio.handheld.sidebar.plugins.EnginePacks.VISUAL),
                                "upscale/" + name))) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        }
    }

    private void allocate(int i, int w, int h) {
        glBindTexture(GL_TEXTURE_2D, textures[i]);
        parameters(GL_TEXTURE_2D);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);
        glBindFramebuffer(GL_FRAMEBUFFER, fbos[i - 1]);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[i], 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
            throw new IllegalStateException("FBO 不完整");
    }

    static void parameters(int target) {
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }

    private static int shader(int type, String code) {
        int id = glCreateShader(type);
        glShaderSource(id, code);
        glCompileShader(id);
        int[] ok = new int[1];
        glGetShaderiv(id, GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = glGetShaderInfoLog(id);
            glDeleteShader(id);
            throw new IllegalStateException("GLSL: " + log);
        }
        return id;
    }

    static int program(String fragment) {
        int vs = shader(GL_VERTEX_SHADER, VERTEX), fs = 0, p = 0;
        try {
            fs = shader(GL_FRAGMENT_SHADER, fragment);
            p = glCreateProgram();
            glAttachShader(p, vs);
            glAttachShader(p, fs);
            glLinkProgram(p);
            int[] ok = new int[1];
            glGetProgramiv(p, GL_LINK_STATUS, ok, 0);
            if (ok[0] == 0) throw new IllegalStateException(glGetProgramInfoLog(p));
            return p;
        } catch (Exception e) {
            if (p != 0) glDeleteProgram(p);
            throw e;
        } finally {
            glDeleteShader(vs);
            if (fs != 0) glDeleteShader(fs);
        }
    }

    void pass(int p, int target, int tex, int fbo, int w, int h) {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, w, h);
        glUseProgram(p);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(target, tex);
        glUniform1i(glGetUniformLocation(p, "ps0"), 0);
        glUniform2f(glGetUniformLocation(p, "inputSize"), iw, ih);
        glUniform2f(glGetUniformLocation(p, "outputSize"), ow, oh);
        glUniform1f(glGetUniformLocation(p, "sharpness"), UpscaleSession.sharpen / 100f);
        glUniform4f(glGetUniformLocation(p, "ViewportInfo[0]"), 1f / iw, 1f / ih, iw, ih);
        if (p == oes) glUniformMatrix4fv(glGetUniformLocation(p, "transform"), 1, false, matrix, 0);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    void resize(int w, int h) {
        iw = w;
        ih = h;
        texture.setDefaultBufferSize(w, h);
        if (scaleBuffers) allocate(1, w, h);
        check("输入尺寸更新");
    }

    void latch() {
        texture.updateTexImage();
        texture.getTransformMatrix(matrix);
    }

    // The capture context can outlive scaling when generation/recording continues.
    void releaseScaleBuffers() {
        if (!scaleBuffers) return;
        for (int i = 1; i <= 3; i++) allocate(i, 1, 1);
        scaleBuffers = easuBuffer = false;
        gpuMs = -1;
    }

    void draw() {
        int q = -1;
        boolean needsEasu =
                (iw != ow || ih != oh) && UpscaleSession.algorithm.equals("FSR") && !baseline;
        if (easuBuffer != needsEasu) {
            allocate(2, needsEasu ? ow : 1, needsEasu ? oh : 1);
            easuBuffer = needsEasu;
        }
        if (timer) {
            int[] value = new int[1];
            glGetIntegerv(0x8FBB, value, 0);
            boolean disjoint = value[0] != 0;
            for (int i = 0; i < queries.length; i++)
                if (pending[i]) {
                    glGetQueryObjectuiv(queries[i], GL_QUERY_RESULT_AVAILABLE, value, 0);
                    if (value[0] != 0) {
                        glGetQueryObjectuiv(queries[i], GL_QUERY_RESULT, value, 0);
                        if (!disjoint) gpuMs = Integer.toUnsignedLong(value[0]) / 1e6;
                        pending[i] = false;
                    }
                }
            if (disjoint) gpuMs = -1;
            if (!pending[queryIndex]) {
                q = queryIndex;
                glBeginQuery(0x88BF, queries[q]);
                queryIndex = (queryIndex + 1) % queries.length;
            }
        }
        pass(oes, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textures[0], fbos[0], iw, ih);
        if (baseline) pass(bilinear, GL_TEXTURE_2D, textures[1], fbos[2], ow, oh);
        else if (iw == ow && ih == oh) pass(rcas, GL_TEXTURE_2D, textures[1], fbos[2], ow, oh);
        else if (needsEasu) {
            pass(easu, GL_TEXTURE_2D, textures[1], fbos[1], ow, oh);
            pass(rcas, GL_TEXTURE_2D, textures[2], fbos[2], ow, oh);
        } else pass(sgsr, GL_TEXTURE_2D, textures[1], fbos[2], ow, oh);
        if (q >= 0) {
            glEndQuery(0x88BF);
            pending[q] = true;
        }
        check("渲染");
    }

    void copySource(int fbo, int w, int h, boolean up) {
        if (up) pass(bilinear, GL_TEXTURE_2D, textures[3], fbo, w, h);
        else pass(oes, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textures[0], fbo, w, h);
    }

    void copyTexture(int id, int fbo, int w, int h) {
        pass(bilinear, GL_TEXTURE_2D, id, fbo, w, h);
    }

    final class Sink implements AutoCloseable {
        final int width, height;
        private EGLSurface target;

        Sink(Surface surface, int w, int h) {
            width = w;
            height = h;
            target =
                    EGL14.eglCreateWindowSurface(
                            egl, config, surface, new int[] {EGL14.EGL_NONE}, 0);
            if (target == null || target == EGL14.EGL_NO_SURFACE)
                throw new IllegalStateException("无法连接画面输出 " + EGL14.eglGetError());
        }

        void sendTexture(int id, long timeNs) {
            if (!EGL14.eglMakeCurrent(egl, target, target, context))
                throw new IllegalStateException("输出已断开");
            copyTexture(id, 0, width, height);
            present(timeNs);
        }

        void send(boolean scaled, boolean generated, long timeNs) {
            if (!EGL14.eglMakeCurrent(egl, target, target, context))
                throw new IllegalStateException("输出已断开 " + EGL14.eglGetError());
            if (scaled) pass(bilinear, GL_TEXTURE_2D, textures[3], 0, width, height);
            else
                pass(
                        oes,
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                        generated ? generatedId : textures[0],
                        0,
                        width,
                        height);
            present(timeNs);
        }

        private void present(long timeNs) {
            EGLExt.eglPresentationTimeANDROID(egl, target, timeNs);
            if (!EGL14.eglSwapBuffers(egl, target))
                throw new IllegalStateException("提交画面失败 " + EGL14.eglGetError());
        }

        public void close() {
            if (target == null) return;
            EGL14.eglMakeCurrent(egl, window, window, context);
            EGL14.eglDestroySurface(egl, target);
            target = null;
        }
    }

    private int generatedId;
    private SurfaceTexture generatedTexture;
    private Surface nativeSurface;

    Surface generatedInput(Handler handler, Runnable ready) {
        int[] ids = new int[1];
        glGenTextures(1, ids, 0);
        generatedId = ids[0];
        glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, generatedId);
        parameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES);
        generatedTexture = new SurfaceTexture(generatedId);
        generatedTexture.setDefaultBufferSize(ow, oh);
        generatedTexture.setOnFrameAvailableListener(
                t -> {
                    if (t == generatedTexture) ready.run();
                },
                handler);
        nativeSurface = new Surface(generatedTexture);
        return nativeSurface;
    }

    long latchGenerated() {
        generatedTexture.updateTexImage();
        generatedTexture.getTransformMatrix(matrix);
        return generatedTexture.getTimestamp();
    }

    void releaseGenerated() {
        if (nativeSurface != null) {
            nativeSurface.release();
            nativeSurface = null;
        }
        if (generatedTexture != null) {
            generatedTexture.setOnFrameAvailableListener(null);
            generatedTexture.release();
            generatedTexture = null;
            glDeleteTextures(1, new int[] {generatedId}, 0);
            generatedId = 0;
        }
    }

    static void check(String stage) {
        int e = glGetError();
        if (e != GL_NO_ERROR)
            throw new IllegalStateException(stage + " GL 0x" + Integer.toHexString(e));
    }

    public void close() {
        releaseGenerated();
        if (texture != null) {
            texture.setOnFrameAvailableListener(null);
            texture.release();
            texture = null;
        }
        if (input != null) {
            input.release();
            input = null;
        }
        if (egl != null && egl != EGL14.EGL_NO_DISPLAY) {
            for (int p : new int[] {oes, bilinear, easu, rcas, sgsr})
                if (p != 0) glDeleteProgram(p);
            glDeleteTextures(4, textures, 0);
            glDeleteFramebuffers(3, fbos, 0);
            if (timer) glDeleteQueries(queries.length, queries, 0);
            EGL14.eglMakeCurrent(
                    egl, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (window != null) EGL14.eglDestroySurface(egl, window);
            if (context != null) EGL14.eglDestroyContext(egl, context);
            EGL14.eglTerminate(egl);
            egl = null;
        }
    }
}
