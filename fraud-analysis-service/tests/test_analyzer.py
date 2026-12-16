import unittest
from datetime import datetime, timedelta

from app.analyzer import (analyze_transactions, calculate_distance_km,
                          calculate_frequency_behavior_risk, calculate_location_behavior_risk,
                          get_behavior_category, tiered_risk, LOCATION_THRESHOLDS_KM)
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

    def test_frequency_tiers_keep_inclusive_boundaries(self):
        now = datetime(2026, 1, 1)
        for count, expected in [(2, 0), (3, 25), (4, 25), (5, 50), (6, 50),
                                (7, 75), (8, 75), (9, 100)]:
            history = [TransactionData(amount=100, status="SUCCESS",
                                       created_at=now + timedelta(seconds=i))
                       for i in range(count)]
            self.assertEqual((count, expected), calculate_frequency_behavior_risk(history))

    def test_location_tiers_keep_inclusive_boundaries(self):
        for value, expected in [(100, 0), (100.01, 25), (300, 25), (700, 50),
                                (1000, 75), (1000.01, 100)]:
            self.assertEqual(expected, tiered_risk(value, LOCATION_THRESHOLDS_KM))
        tx = TransactionData(amount=100, status="SUCCESS", latitude=0, longitude=0,
                             created_at=datetime(2026, 1, 1))
        self.assertEqual((0.0, 0.0), calculate_location_behavior_risk(tx, [tx]))

    def test_behavior_category_boundaries(self):
        self.assertEqual("NORMAL", get_behavior_category(30))
        self.assertEqual("SLIGHTLY_ABNORMAL", get_behavior_category(30.01))
        self.assertEqual("SLIGHTLY_ABNORMAL", get_behavior_category(60))
        self.assertEqual("HIGHLY_ABNORMAL", get_behavior_category(60.01))
