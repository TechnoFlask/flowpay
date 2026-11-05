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
The status of a KYC Application whose identity details could not be confirmed, recorded with a Rejection Reason. The Customer may submit a new KYC Application after a Cooldown, unless they are Review Required.

**Rejection Reason**:
A code from a fixed set explaining why a KYC Application was Rejected. Only codes the Customer can act on are shown to them.

**Cooldown**:
The waiting period after a rejection before the Customer may submit again. It grows with each rejection.

**Review Required**:
A Customer who has reached the rejection cap (5 rejections since the latest review). They cannot submit until a human reviews them.

**Verified Customer**:
A Customer with a Verified KYC Application.

**Identity Registry**:
The external authority that confirms identity details. In FlowPay it is simulated, with deterministic outcomes, and trusted.
_Avoid_: KYC provider, government API
