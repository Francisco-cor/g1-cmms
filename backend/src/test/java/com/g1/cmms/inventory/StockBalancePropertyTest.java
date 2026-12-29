package com.g1.cmms.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.shared.DomainException;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

class StockBalancePropertyTest {

    enum Op {
        RECEIVE,
        RESERVE,
        RELEASE,
        ISSUE
    }

    record Command(Op op, int amount) {}

    @Provide
    Arbitrary<List<Command>> commandSequences() {
        Arbitrary<Command> cmd = Combinators.combine(
                        Arbitraries.of(Op.class), Arbitraries.integers().between(1, 20))
                .as(Command::new);
        return cmd.list().ofMinSize(1).ofMaxSize(50);
    }

    @Property(tries = 1000)
    void noValidCommandSequenceEverLeavesNegativeStock(
            @ForAll("commandSequences") @Size(min = 1, max = 50) List<Command> cmds) {
        StockBalance balance = new StockBalance(0, 0);
        for (Command c : cmds) {
            try {
                balance = switch (c.op()) {
                    case RECEIVE -> balance.receive(c.amount());
                    case RESERVE -> balance.reserve(c.amount());
                    case RELEASE -> balance.release(c.amount());
                    case ISSUE -> balance.issue(c.amount());
                };
            } catch (DomainException.ConflictException ignored) {
                // Rejected invalid operation must leave balance intact
            }
            assertThat(balance.qty()).isGreaterThanOrEqualTo(0);
            assertThat(balance.reserved()).isGreaterThanOrEqualTo(0);
            assertThat(balance.reserved()).isLessThanOrEqualTo(balance.qty());
            assertThat(balance.available()).isGreaterThanOrEqualTo(0);
        }
    }
}
