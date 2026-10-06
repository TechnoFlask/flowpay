# KYC

Verifies that a Customer is who they claim to be, and owns the verified identity details and the verification outcome.

## Language

**KYC Application**:
A Customer's submission of identity details (legal name, date of birth, PAN, phone) for verification. A Customer has at most one open KYC Application.
_Avoid_: KYC request, KYC form

**Submitted**:
The status of a KYC Application awaiting a verification outcome.

**Verified**:
The status of a KYC Application whose identity details were confirmed.

**Rejected**:
The status of a KYC Application whose identity details could not be confirmed. The Customer may submit a new KYC Application afterwards.

**Verified Customer**:
A Customer with a Verified KYC Application.

**Identity Registry**:
The external authority that confirms identity details. In FlowPay it is simulated, with deterministic outcomes.
_Avoid_: KYC provider, government API
