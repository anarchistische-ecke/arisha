e.id IS NOT NULL AND e.entity_type='INVENTORY_OWNERSHIP' AND e.entity_id=c.installation_id
AND e.source='APPLICATION' AND e.precision='EXACT'
AND ((c.state='ACTIVE' AND e.event_type IN ('INVENTORY_OWNERSHIP_HANDED_OFF','INVENTORY_REFRESH_RESUMED'))
  OR (c.state='PAUSED' AND e.event_type='INVENTORY_REFRESH_PAUSED'))
AND e.after_values->>'owner'='FULL' AND e.after_values->>'epoch'=c.owner_epoch::text
AND e.after_values->>'state'=c.state AND e.after_values->>'policyHash'=c.policy_hash
AND e.metadata->>'projectionFingerprint'=c.reviewed_fingerprint
AND (e.metadata-'actorKind'-'fixtureOnly'-'projectionFingerprint')=c.review
AND c.review->>'mapping'='inventory-topology-v1'
AND c.review->>'scope'='COMPLETE_TOPOLOGY_INCLUDING_HIDDEN_EXCLUDED_AND_MULTIPLE_ATTACHMENTS'
AND c.review->>'dates'='PRESERVE_LOCAL_TIMESTAMP_AND_PROJECT_LOCAL_DATE_WITHOUT_ZONE_CONVERSION'
AND c.review->>'rollback'='PAUSE_REFRESH_RETAIN_FULL_OWNER_REQUIRE_COMPATIBLE_IMAGE'
AND c.review->>'maxRowsPerGroup'='10000'
AND c.review->>'evidenceSha256' ~ '^[a-f0-9]{64}$'
AND c.review->>'applicationImageSha256' ~ '^[a-f0-9]{64}$'
AND c.review->>'compatibleRollbackImageSha256' ~ '^[a-f0-9]{64}$'
AND c.review->>'compatibilityEvidenceSha256' ~ '^[a-f0-9]{64}$'
AND (
(c.review->>'version'='inventory-fixture-handoff-v1' AND e.metadata->>'fixtureOnly'='true'
AND c.policy_hash=encode(sha256(convert_to(concat_ws('|',
  c.review->>'version',c.installation_id::text,c.review->>'mapping',
  c.review->>'scope',c.review->>'dates',c.review->>'rollback',c.review->>'maxRowsPerGroup',
  c.reviewed_fingerprint,c.review->>'evidenceSha256',c.review->>'applicationImageSha256',
  c.review->>'compatibleRollbackImageSha256',c.review->>'compatibilityEvidenceSha256'),'UTF8')),'hex'))
OR
(c.review->>'version'='inventory-production-handoff-v1'
AND e.metadata->>'fixtureOnly'='false' AND e.metadata->>'actorKind'='APPLICATION_USER' AND e.actor_user_id IS NOT NULL
AND c.review->>'sourceIdentitySha256' ~ '^[a-f0-9]{64}$'
AND c.review->>'scopeDateDecisionSha256' ~ '^[a-f0-9]{64}$'
AND c.review->>'legacyRetirementEvidenceSha256' ~ '^[a-f0-9]{64}$'
AND c.review->>'permitSha256' ~ '^[a-f0-9]{64}$'
AND c.policy_hash=encode(sha256(convert_to(concat_ws('|',
  c.review->>'version',c.installation_id::text,c.review->>'mapping',
  c.review->>'scope',c.review->>'dates',c.review->>'rollback',c.review->>'maxRowsPerGroup',
  c.reviewed_fingerprint,c.review->>'evidenceSha256',c.review->>'applicationImageSha256',
  c.review->>'compatibleRollbackImageSha256',c.review->>'compatibilityEvidenceSha256',c.review->>'sourceIdentitySha256',
  c.review->>'scopeDateDecisionSha256',c.review->>'legacyRetirementEvidenceSha256',c.review->>'permitSha256'),'UTF8')),'hex'))
)
