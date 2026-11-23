
resource "aws_iam_policy" "lbc" {
  name   = "exchange-lb-controller"
  policy = file("${path.module}/lbc-iam-policy.json")
}

resource "aws_iam_role" "lbc" {
  name = "exchange-lb-controller"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "pods.eks.amazonaws.com" }
      Action    = ["sts:AssumeRole", "sts:TagSession"]
    }]
  })
}

resource "aws_iam_role_policy_attachment" "lbc" {
  role       = aws_iam_role.lbc.name
  policy_arn = aws_iam_policy.lbc.arn
}

resource "aws_eks_pod_identity_association" "lbc" {
  cluster_name    = aws_eks_cluster.main.name
  namespace       = "kube-system"
  service_account = "aws-load-balancer-controller"
  role_arn        = aws_iam_role.lbc.arn
}

output "vpc_id" {
  value = aws_vpc.main.id
}

resource "helm_release" "lbc" {
  name       = "aws-load-balancer-controller"
  namespace  = "kube-system"
  repository = "https://aws.github.io/eks-charts"
  chart      = "aws-load-balancer-controller"
  version    = "3.6.3"

  set = [
    { name = "clusterName", value = aws_eks_cluster.main.name },
    { name = "serviceAccount.name", value = "aws-load-balancer-controller" },
    { name = "region", value = "eu-central-1" },
    { name = "vpcId", value = aws_vpc.main.id },
  ]

  depends_on = [
    aws_autoscaling_group.node,
    aws_eks_addon.pod_identity,
    aws_eks_pod_identity_association.lbc,
    aws_iam_role_policy_attachment.lbc,
  ]
}