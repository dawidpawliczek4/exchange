resource "aws_acm_certificate" "exchange" {
  domain_name       = "exchange-aws.pawliczek.dev"
  validation_method = "DNS"

  lifecycle {
    create_before_destroy = true
  }
}

output "certificate_validation" {
  value = [
    for option in aws_acm_certificate.exchange.domain_validation_options : {
      name  = option.resource_record_name
      type  = option.resource_record_type
      value = option.resource_record_value
    }
  ]
}
