package runtime.retryprobe;

import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.retry.annotation.Retryable;
import io.micronaut.runtime.Micronaut;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import jakarta.inject.Singleton;
import java.util.concurrent.atomic.AtomicInteger;

/** Application whose retry support is supplied entirely by an external module JAR. */
public final class Bootstrap {
    public static void main(String[] args) throws Exception {
        // A deliberate failure without the external module proves it is not baked into graal-mn.
        Class.forName("io.micronaut.retry.annotation.Retryable");
        Micronaut.run(Bootstrap.class, args);
    }

    @Singleton
    public static class RetryingService {
        @Retryable(attempts = "3", delay = "1ms")
        public String invoke(AtomicInteger attempts) {
            int attempt = attempts.incrementAndGet();
            if (attempt < 3) {
                throw new IllegalStateException("Transient failure on attempt " + attempt);
            }
            return "success after " + attempt + " attempts";
        }
    }

    @Controller("/retry")
    @ExecuteOn(TaskExecutors.BLOCKING)
    public static class RetryController {
        private final RetryingService service;

        public RetryController(RetryingService service) {
            this.service = service;
        }

        @Get(produces = "text/plain")
        public String index() {
            // Each HTTP request gets a fresh counter: HTTP polling cannot masquerade as AOP retries.
            return service.invoke(new AtomicInteger());
        }
    }
}
