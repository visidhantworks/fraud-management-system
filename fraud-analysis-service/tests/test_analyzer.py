import unittest
from datetime import datetime, timedelta

from app.analyzer import analyze_transactions, calculate_distance_km
from app.models import FraudAnalysisRequest, TransactionData


class AnalyzerHistoryTests(unittest.TestCase):
    def analyze(self, *statuses):
        def payment(status, index):
            return TransactionData(amount=100, status=status,
                                   created_at=datetime(2026, 1, 1) + timedelta(minutes=5 * index))

        return analyze_transactions(FraudAnalysisRequest(
            user_id=1,
            current_transaction=payment("SUCCESS", len(statuses)),
            transaction_history=[payment(status, i) for i, status in enumerate(statuses)],
        ))

    def test_only_approved_payments_are_successful(self):
        result = self.analyze("SUCCESS", "blocked", "FAILED", "SECURITY_CHALLENGE_REQUIRED")
        self.assertEqual(4, result.transaction_count)
        self.assertEqual(1, result.successful_transactions)
        self.assertEqual(1, result.failed_transactions)
        self.assertEqual(25, result.failed_transaction_ratio)

    def test_blocked_and_pending_remain_in_history(self):
        result = self.analyze("BLOCKED", "SECURITY_CHALLENGE_REQUIRED")
        self.assertEqual(2, result.transaction_count)
        self.assertEqual(0, result.successful_transactions)
        self.assertEqual(0, result.failed_transactions)
        self.assertEqual(0, result.failure_behavior_risk)

    def test_current_payment_is_excluded(self):
        result = self.analyze()
        self.assertEqual(0, result.successful_transactions)
        self.assertEqual(0, result.transaction_count)

    def test_antipodal_coordinates_are_finite(self):
        self.assertAlmostEqual(20015.0868, calculate_distance_km(90, 0, -90, 180), places=3)
