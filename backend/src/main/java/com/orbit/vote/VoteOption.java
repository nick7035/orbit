package com.orbit.vote;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** vote_options — 투표 선택지 */
@Entity
@Table(name = "vote_options")
public class VoteOption {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "vote_id", nullable = false)
    private Long voteId;

    /** 글자 수 제한이 없어요 (V95 부터 text) */
    @Column(nullable = false, columnDefinition = "text")
    private String label;

    @Column(nullable = false)
    private int position;

    protected VoteOption() {
    }

    public VoteOption(Long voteId, String label, int position) {
        this.voteId = voteId;
        this.label = label;
        this.position = position;
    }

    public Long getId() {
        return id;
    }

    public Long getVoteId() {
        return voteId;
    }

    public String getLabel() {
        return label;
    }

    public int getPosition() {
        return position;
    }
}
