
resource "aws_ecr_repository" "gateway" {
  name         = "exchange/gateway"
  force_delete = true
}

output "gateway_repo" {
  value = aws_ecr_repository.gateway.repository_url
}

resource "aws_ecr_repository" "matching" {
  name         = "exchange/matching"
  force_delete = true
}

output "matching_repo" {
  value = aws_ecr_repository.matching.repository_url
}