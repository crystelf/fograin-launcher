import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

/**
 * Minimal Pojav renderer probe, executed inside the embedded JVM.
 *
 * It creates a window through the Pojav GLFW bridge, makes its context
 * current, then creates a 64x64 colour+depth framebuffer and prints the
 * status. Used by `PojavProbeTest` to separate renderer bugs from Minecraft.
 */
public final class PojavProbe {
    private PojavProbe() {
    }

    public static void main(String[] args) {
        System.out.println("probe: glfwInit=" + GLFW.glfwInit());
        if (!GLFW.glfwInit()) {
            System.out.println("probe: glfw-init-failed");
            return;
        }
        GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_OPENGL_API);
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long window = GLFW.glfwCreateWindow(1280, 720, "probe", 0L, 0L);
        System.out.println("probe: window=" + window);
        GLFW.glfwMakeContextCurrent(window);
        GL.createCapabilities();
        System.out.println("probe: GL_VERSION=" + GL11.glGetString(GL11.GL_VERSION));
        System.out.println("probe: GL_RENDERER=" + GL11.glGetString(GL11.GL_RENDERER));
        System.out.println("probe: tex=" + GL11.glGenTextures()
                + " buf=" + GL15.glGenBuffers());

        int fbo = GL30.glGenFramebuffers();
        System.out.println("probe: fbo=" + fbo);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        int texture = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 64, 64, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, texture, 0);
        int renderbuffer = GL30.glGenRenderbuffers();
        System.out.println("probe: rb=" + renderbuffer);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, renderbuffer);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL30.GL_DEPTH_COMPONENT24, 64, 64);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                GL30.GL_RENDERBUFFER, renderbuffer);
        System.out.println("probe: fboStatus=0x"
                + Integer.toHexString(GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)));
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        System.out.println("probe: mainStatus=0x"
                + Integer.toHexString(GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)));
        System.out.println("probe: done");
        System.out.flush();
        GLFW.glfwDestroyWindow(window);
        GLFW.glfwTerminate();
    }
}
