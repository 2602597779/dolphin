package com.dolphin.ticket.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReciprocalRankFusionTest {

    @Test
    void itemRankedByBothChannelsWins() {
        List<ReciprocalRankFusion.Ranked> fused = ReciprocalRankFusion.fuse(
                List.of("a", "b", "c"),
                List.of("b", "d"),
                60);

        assertThat(fused).extracting(ReciprocalRankFusion.Ranked::id)
                .containsExactly("b", "a", "d", "c");
        assertThat(fused.get(0).score()).isGreaterThan(fused.get(1).score());
    }

    @Test
    void emptyChannelsProduceEmptyResult() {
        assertThat(ReciprocalRankFusion.fuse(List.of(), List.of(), 60)).isEmpty();
    }

    @Test
    void sameItemInBothChannelsSumsReciprocalRanks() {
        List<ReciprocalRankFusion.Ranked> fused = ReciprocalRankFusion.fuse(
                List.of("x"),
                List.of("x"),
                60);

        assertThat(fused).hasSize(1);
        assertThat(fused.get(0).score()).isEqualTo(2.0 / 61.0, org.assertj.core.data.Offset.offset(1e-12));
    }
}
