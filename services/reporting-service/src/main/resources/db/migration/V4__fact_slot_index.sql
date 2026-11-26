-- The admin summary (issue #69) sums a range of days, at most 31, from fact tables that keep every
-- row for good. Without an index on slot, each read scans every fact ever recorded; with one, it
-- reads only the range's rows. The cost is one more index to write per fact.

CREATE INDEX ix_funding_fact_slot ON funding_fact (slot);
CREATE INDEX ix_transfer_fact_slot ON transfer_fact (slot);
