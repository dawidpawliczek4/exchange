package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.contracts.command.CancelOrderCommand;
import com.dawidpawliczek.contracts.command.Command;
import com.dawidpawliczek.engine.fact.Fact;
import com.dawidpawliczek.engine.ports.EngineOutput;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class OrderServiceCheckpointTest {


    private record Emitted(long timestamp, List<Fact> facts) {}

    private static final class RecordingOutput implements EngineOutput {
        private final List<Emitted> emitted = new ArrayList<>();

        @Override
        public void emit(long timestamp, List<Fact> facts) {
            for (Fact fact : facts) {
                if (fact instanceof )
            }
            emitted.add(new Emitted(timestamp, List.copyOf(facts)));
        }

        @Override
        public byte[] checkpoint() {
            return new byte[0];
        }

        @Override
        public void writeFromCheckpoint(byte[] state) { }

        List<Emitted> drainEmitted() {
            var out = List.copyOf(emitted);
            emitted.clear();
            return out;
        }

        List<Fact> drainAll() {
            return drainEmitted().stream().flatMap(e -> e.facts().stream()).toList();
        }
    }



    private static void submit(OrderService service, Command cmd, long offset) throws InterruptedException {
        service.submit(cmd, offset).join();
    }


    @Test
    void replayedFactsAndTimestampsAreIdenticalToTheOriginals() throws InterruptedException {
        var log = new RecordingCommandLog();
        var original = new OrderServiceTest.RecordingOutput();
        var ticking = new AtomicLong(1_000);
        var writer = new OrderService(log, original, ticking::getAndIncrement);
        seed(writer, 0, 7, 9);
        submit(writer, sell(7, 1, 100, 5), 10);
        submit(writer, buy(9, 1, 101, 8), 11);
        submit(writer, new CancelOrderCommand(9, 1), 12);
        submit(writer, sell(55, 1, 100, 5), 13);
        writer.close();

        var output = new OrderServiceTest.RecordingOutput();
        var recovered = new OrderService(log, output, () -> 42);
        assertEquals(original.drainEmitted(), output.drainEmitted());
        recovered.close();
    }
}
