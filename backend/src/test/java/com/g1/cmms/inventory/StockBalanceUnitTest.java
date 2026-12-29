package com.g1.cmms.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.g1.cmms.shared.DomainException;
import org.junit.jupiter.api.Test;

/** Deterministic unit tests complementing jqwik property tests for high PIT mutation score. */
class StockBalanceUnitTest {

    @Test
    void constructorRejectsInvalidInvariants() {
        assertThatThrownBy(() -> new StockBalance(-1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StockBalance(5, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StockBalance(3, 4)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void receiveReserveReleaseIssueLifecycleAndBoundaries() {
        StockBalance b = new StockBalance(0, 0).receive(10);
        assertThat(b.qty()).isEqualTo(10);
        assertThat(b.available()).isEqualTo(10);

        b = b.reserve(4);
        assertThat(b.reserved()).isEqualTo(4);
        assertThat(b.available()).isEqualTo(6);

        // Cannot reserve more than available
        StockBalance finalB1 = b;
        assertThatThrownBy(() -> finalB1.reserve(7)).isInstanceOf(DomainException.ConflictException.class);
        // Exact boundary reserve succeeds
        StockBalance maxed = b.reserve(6);
        assertThat(maxed.available()).isZero();

        // Release boundary
        StockBalance released = b.release(4);
        assertThat(released.reserved()).isZero();
        assertThatThrownBy(() -> released.release(1)).isInstanceOf(DomainException.ConflictException.class);

        // Issue boundary: qty=10, reserved=4 -> issuing 3 leaves qty=7, reserved=1
        StockBalance issued = b.issue(3);
        assertThat(issued.qty()).isEqualTo(7);
        assertThat(issued.reserved()).isEqualTo(1);
        // Issuing 5 when reserved=1 -> qty=2, reserved=0
        StockBalance issued2 = issued.issue(5);
        assertThat(issued2.qty()).isEqualTo(2);
        assertThat(issued2.reserved()).isZero();
        // Issuing exact remaining succeeds; issuing > remaining fails
        assertThat(issued2.issue(2).qty()).isZero();
        assertThatThrownBy(() -> issued2.issue(3)).isInstanceOf(DomainException.ConflictException.class);
    }

    @Test
    void nonPositiveQuantitiesRejectedWithBadRequest() {
        StockBalance b = new StockBalance(5, 2);
        assertThatThrownBy(() -> b.receive(0)).isInstanceOf(DomainException.BadRequestException.class);
        assertThatThrownBy(() -> b.reserve(0)).isInstanceOf(DomainException.BadRequestException.class);
        assertThatThrownBy(() -> b.release(-1)).isInstanceOf(DomainException.BadRequestException.class);
        assertThatThrownBy(() -> b.issue(0)).isInstanceOf(DomainException.BadRequestException.class);
    }
}
