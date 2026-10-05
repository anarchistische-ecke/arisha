(c.review->>'version'='inventory-fixture-handoff-v1' AND i.database_product='SYNTHETIC_FIXTURE')
OR (c.review->>'version'='inventory-production-handoff-v1' AND i.database_product='Microsoft SQL Server'
  AND i.read_enabled AND NOT i.write_enabled)
