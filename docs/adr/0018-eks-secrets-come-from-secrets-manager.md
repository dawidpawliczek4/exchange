# ADR-0018: On EKS secrets come from AWS Secrets Manager through an operator

Status: accepted · Date: 2026-12-29

## Context

Kustomize built the cluster secret from a file on one laptop. The EKS environment is
destroyed after every session, so each deploy depended on that file. The database password
stood in the manifests.

The same manifests run on EKS and in the homelab, and pods read a Kubernetes secret in
both. Variants considered for EKS:
- keep the local file;
- let the deploy recipe copy values from AWS, which still passes them through the laptop;
- mount them with the Secrets Store CSI driver, which needs volumes in the pod manifests;
- let the services call AWS, which ties them to one cloud and leaves out the database;
- run the External Secrets Operator, which writes a regular Kubernetes secret.

## Decision

One secret in AWS Secrets Manager holds all values of the EKS environment as a JSON object.
The External Secrets Operator copies it into the Kubernetes secret the pods already read.

The AWS secret belongs to the shared Terraform stack, so it outlives the cluster. The
operator and its role belong to the cluster stack. The role reaches the operator through
EKS Pod Identity and can read this one secret.

Terraform creates the secret without a value. The values are written with the AWS CLI, so
they never enter the Terraform state.

The homelab keeps its local file, and kind keeps development values in the repository.

## Consequences

- A new cluster gets its secrets with no local file and no stored AWS key.
- The pod manifests are the same in every environment. Only the source of the secret
  differs.
- The operator refreshes the Kubernetes secret every hour but does not restart pods. A
  changed value needs a manual restart.
- The cluster runs one more operator, and its resource types must exist before the
  manifests are applied.
- The operator must still run when its resources are deleted, so the teardown removes them
  before Terraform destroys the cluster.
- The homelab secrets still depend on one laptop.
