CREATE INDEX ix_change_event_observation_timeline ON change_event(observed_at DESC, id DESC);
CREATE INDEX ix_change_event_actor_timeline ON change_event(actor_user_id, observed_at DESC, id DESC)
    WHERE source = 'APPLICATION';
