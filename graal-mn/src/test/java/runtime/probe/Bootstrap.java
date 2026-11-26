package runtime.probe;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.runtime.Micronaut;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.util.Arrays;

public final class Bootstrap {
    public static void main(String[] args) {
        System.out.println("PROBE_MAIN=" + Arrays.toString(args));
        Micronaut.run(Bootstrap.class, args);
    }

    @Singleton
    public static class GreetingService {
        private final String message;

        public GreetingService(@Value("${probe.message}") String message) {
            this.message = message;
        }
    }

    @Controller("/probe")
    public static class ProbeController {
        private final GreetingService service;

        public ProbeController(GreetingService service) {
            this.service = service;
        }

        @Get
        public Message index() {
            return new Message(service.message);
        }
    }

    @Serdeable
    public record Message(String message) {}
}
