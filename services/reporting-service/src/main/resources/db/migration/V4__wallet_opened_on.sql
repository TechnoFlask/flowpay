-- The day each Wallet was opened, so the summary can say how many were opened this month (ADR-0014).
--
-- The India day of the event's own time, never the exact time: a day is all the count needs. Unlike a
-- fact's slot it can't be moved to another time zone later, which a count per month doesn't need.
--
-- Null for a Wallet counted before this column existed. It still counts in the total, and in no month.
ALTER TABLE wallet ADD COLUMN opened_on date;
