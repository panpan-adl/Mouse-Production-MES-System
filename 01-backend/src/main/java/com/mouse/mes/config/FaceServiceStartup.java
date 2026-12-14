package com.mouse.mes.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.net.*;
import java.net.http.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Locale;

/** Optional local development helper; failures never abort MES startup. */
@Component
@ConditionalOnProperty(name="mes.face.enabled", havingValue="true")
public class FaceServiceStartup implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(FaceServiceStartup.class);
    private final ObjectMapper json;
    @Value("${mes.face.endpoint:http://127.0.0.1:8091}") private URI endpoint;
    @Value("${mes.face.model:yunet-sface-fivepoint-v2}") private String model;
    @Value("${mes.face.secret:}") private String secret;
    @Value("${mes.face.autostart.enabled:true}") private boolean autoStart;
    @Value("${mes.face.autostart.project-root:}") private String configuredRoot;
    @Value("${mes.face.autostart.timeout-seconds:90}") private int timeout;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
        .proxy(new ProxySelector() {
            public java.util.List<Proxy> select(URI uri) { return java.util.List.of(Proxy.NO_PROXY); }
            public void connectFailed(URI uri, SocketAddress address, java.io.IOException error) { }
        }).build();
    public FaceServiceStartup(ObjectMapper json) { this.json = json; }

    @Override public void run(ApplicationArguments args) {
        try {
            if (ready()) { LOG.info("Face service ready; reusing existing service at {}", endpoint); return; }
            if (!autoStart) { unavailable("automatic startup disabled"); return; }
            if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")) {
                unavailable("automatic startup supports local Windows only; start the Python service separately"); return;
            }
            String host = endpoint.getHost();
            if (!"http".equals(endpoint.getScheme()) || !("127.0.0.1".equals(host) || "localhost".equals(host))
                    || endpoint.getPort()!=8091 || !(endpoint.getPath().isEmpty() || "/".equals(endpoint.getPath()))) {
                unavailable("configured endpoint is not the managed local http://127.0.0.1:8091 service"); return;
            }
            Path root = projectRoot();
            Path runtime = root.resolve(".runtime/face-local");
            Files.createDirectories(runtime);
            // Serialize cooperating Java instances; a second instance waits for readiness.
            try (FileChannel channel=FileChannel.open(runtime.resolve("java-start.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                FileLock lock;
                try { lock=channel.tryLock(); } catch (OverlappingFileLockException e) { lock=null; }
                if (lock==null) { await(null); return; }
                try (FileLock held=lock) {
                    if (ready()) { LOG.info("Face service ready; reusing existing service"); return; }
                    if (listening()) { await(null); return; } // Never compete with an unknown listener.
                    Path python=root.resolve("09-face-inference/.venv/Scripts/python.exe");
                    if (!Files.isRegularFile(python)) {
                        unavailable("project Python missing; run 配置人脸环境.cmd once, then restart Java"); return;
                    }
                    if (secret.length()<32) { unavailable("face service secret missing or invalid"); return; }
                    Path owner=runtime.resolve("java-face-process.json");
                    if (Files.isRegularFile(owner)) {
                        JsonNode record=json.readTree(Files.readString(owner));
                        var existing=ProcessHandle.of(record.path("pid").asLong());
                        if (existing.isPresent() && existing.get().isAlive()
                                && existing.get().info().command().map(c->Path.of(c).equals(python)).orElse(false)
                                && existing.get().info().startInstant().map(t->t.toString().equals(record.path("started").asText())).orElse(false)) {
                            LOG.info("Managed face process still starting; waiting without another launch");
                            await(null); return;
                        }
                    }
                    ProcessBuilder builder=new ProcessBuilder(python.toString(), root.resolve("09-face-inference/app.py").toString());
                    builder.directory(root.toFile());
                    builder.environment().put("MES_FACE_SECRET",secret);
                    builder.environment().put("PYTHONUTF8","1");
                    String models=System.getenv("MES_FACE_MODELS_HOME");
                    if (models==null || models.isBlank()) {
                        String local=System.getenv("LOCALAPPDATA");
                        if (local==null) { unavailable("LOCALAPPDATA missing; configure MES_FACE_MODELS_HOME"); return; }
                        models=Path.of(local,"MouseMES","face-models").toString();
                    }
                    builder.environment().put("DEEPFACE_HOME",models);
                    builder.redirectOutput(ProcessBuilder.Redirect.appendTo(runtime.resolve("java-face.stdout.log").toFile()));
                    builder.redirectError(ProcessBuilder.Redirect.appendTo(runtime.resolve("java-face.stderr.log").toFile()));
                    Process child=builder.start();
                    Files.writeString(owner,json.writeValueAsString(java.util.Map.of("pid",child.pid(),
                        "started",child.info().startInstant().map(Object::toString).orElse(""))));
                    LOG.info("Started local face service pid={}; waiting for health check",child.pid());
                    // Keep the shared helper alive across Java restarts; no shutdown kill of reused services.
                    await(child);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); unavailable("health wait interrupted");
        } catch (Exception e) {
            // Do not log exception messages: configuration/URLs may contain credentials.
            unavailable("startup check failed ("+e.getClass().getSimpleName()+"); see .runtime/face-local logs");
        }
    }
    private Path projectRoot() {
        if (!configuredRoot.isBlank()) {
            Path root=Path.of(configuredRoot).toAbsolutePath().normalize();
            if (Files.isRegularFile(root.resolve("09-face-inference/app.py"))) return root;
            throw new IllegalStateException("Invalid project root");
        }
        for (Path root=Path.of(System.getProperty("user.dir")).toAbsolutePath();root!=null;root=root.getParent()) {
            if (Files.isRegularFile(root.resolve("09-face-inference/app.py"))) return root;
        }
        throw new IllegalStateException("Set mes.face.autostart.project-root for an external working directory");
    }
    private boolean ready() throws InterruptedException {
        try {
            HttpRequest request=HttpRequest.newBuilder(endpoint.resolve("/health")).timeout(Duration.ofSeconds(2)).GET().build();
            HttpResponse<String> response=http.send(request,HttpResponse.BodyHandlers.ofString());
            JsonNode body=json.readTree(response.body());
            return response.statusCode()==200 && "ready".equals(body.path("status").asText())
                && model.equals(body.path("modelVersion").asText());
        } catch (java.io.IOException | IllegalArgumentException e) { return false; }
    }
    private boolean listening() {
        try (Socket socket=new Socket()) { socket.connect(new InetSocketAddress(endpoint.getHost(),8091),1000); return true; }
        catch (java.io.IOException e) { return false; }
    }
    private void await(Process child) throws InterruptedException {
        long deadline=System.nanoTime()+Duration.ofSeconds(Math.max(1,Math.min(timeout,300))).toNanos();
        while (System.nanoTime()<deadline) {
            if (ready()) { LOG.info("Face service health check passed; face login available"); return; }
            if (child!=null && !child.isAlive()) { unavailable("Python exited; see .runtime/face-local/java-face.stderr.log"); return; }
            Thread.sleep(500);
        }
        unavailable("health check timed out or incompatible service on port 8091; check logs and /health");
    }
    private void unavailable(String reason) {
        LOG.warn("Face login unavailable: {}. Password login and other MES services remain running.",reason);
    }
}
