from datetime import timedelta
from math import atan2, cos, radians, sin, sqrt
from statistics import mean

from app.models import FraudAnalysisRequest, FraudAnalysisResponse, TransactionData


EARTH_RADIUS_KM = 6371.0
LOCATION_BUCKET_RADIUS_KM = 100.0
FREQUENCY_THRESHOLDS = (2, 4, 6, 8)
LOCATION_THRESHOLDS_KM = (100, 300, 700, 1000)


def bounded_risk(value: float) -> float:
    return min(max(value, 0), 100)


def tiered_risk(value: float, thresholds: tuple[int, ...]) -> float:
    """Return the score for the first inclusive threshold, or the highest tier."""
    for index, threshold in enumerate(thresholds):
        if value <= threshold:
            return index * 25
    return 100


def calculate_amount_behavior_risk(amount_deviation_percentage: float) -> float:
    return bounded_risk(amount_deviation_percentage / 500 * 100)


def calculate_failure_behavior_risk(failed_transaction_ratio: float) -> float:
    return bounded_risk(failed_transaction_ratio / 50 * 100)


def calculate_distance_km(
    latitude1: float, longitude1: float, latitude2: float, longitude2: float
) -> float:
    lat1, lon1, lat2, lon2 = map(radians, (latitude1, longitude1, latitude2, longitude2))
    delta_lat, delta_lon = lat2 - lat1, lon2 - lon1
    a = sin(delta_lat / 2) ** 2 + cos(lat1) * cos(lat2) * sin(delta_lon / 2) ** 2
    a = max(0.0, min(1.0, a))
    angle = 2 * atan2(sqrt(a), sqrt(1 - a))
    return EARTH_RADIUS_KM * angle


def calculate_frequency_behavior_risk(history: list[TransactionData]) -> tuple[int, float]:
    """Calculate risk using the largest transaction burst in any two-minute window."""
    if len(history) < 2:
        return 0, 0.0

    timestamps = sorted(transaction.created_at for transaction in history)
    window_start = 0
    window_duration = timedelta(minutes=2)
    largest_burst = 0
    for window_end, timestamp in enumerate(timestamps):
        while timestamp - timestamps[window_start] > window_duration:
            window_start += 1
        largest_burst = max(largest_burst, window_end - window_start + 1)

    return largest_burst, tiered_risk(largest_burst, FREQUENCY_THRESHOLDS)


def has_location(transaction: TransactionData) -> bool:
    return transaction.latitude is not None and transaction.longitude is not None


def create_location_buckets(history: list[TransactionData]) -> list[dict]:
    buckets = []
    for transaction in history:
        if not has_location(transaction):
            continue

        for bucket in buckets:
            distance = calculate_distance_km(
                transaction.latitude,
                transaction.longitude,
                bucket["latitude"],
                bucket["longitude"],
            )
            if distance <= LOCATION_BUCKET_RADIUS_KM:
                bucket["count"] += 1
                break
        else:
            buckets.append({
                "latitude": transaction.latitude,
                "longitude": transaction.longitude,
                "count": 1,
            })
    return buckets


def calculate_location_behavior_risk(
    current_transaction: TransactionData, history: list[TransactionData]
) -> tuple[float, float]:
    """Measure distance from the current payment to the nearest historical bucket."""
    if not has_location(current_transaction):
        return 0.0, 0.0
    buckets = create_location_buckets(history)
    if not buckets:
        return 0.0, 0.0

    nearest_distance = min(
        calculate_distance_km(
            current_transaction.latitude,
            current_transaction.longitude,
            bucket["latitude"],
            bucket["longitude"],
        )
        for bucket in buckets
    )
    return nearest_distance, tiered_risk(nearest_distance, LOCATION_THRESHOLDS_KM)


def calculate_behavioral_risk(
    amount_risk: float, failure_risk: float, frequency_risk: float, location_risk: float
) -> float:
    weighted_risk = (
        amount_risk * 0.25
        + failure_risk * 0.20
        + frequency_risk * 0.30
        + location_risk * 0.25
    )
    return bounded_risk(weighted_risk)


def get_behavior_category(behavioral_risk: float) -> str:
    if behavioral_risk <= 30:
        return "NORMAL"
    if behavioral_risk <= 60:
        return "SLIGHTLY_ABNORMAL"
    return "HIGHLY_ABNORMAL"


def empty_history_response() -> FraudAnalysisResponse:
    return FraudAnalysisResponse(
        average_amount=0.0,
        maximum_amount=0.0,
        minimum_amount=0.0,
        transaction_count=0,
        successful_transactions=0,
        failed_transactions=0,
        failed_transaction_ratio=0.0,
        amount_deviation_percentage=0.0,
        amount_behavior_risk=0.0,
        failure_behavior_risk=0.0,
        frequency_behavior_risk=0.0,
        location_behavior_risk=0.0,
        behavioral_risk=0.0,
        behavior_category="NORMAL",
    )


def amount_deviation(current_amount: float, average_amount: float) -> float:
    return abs(current_amount - average_amount) / average_amount * 100 if average_amount > 0 else 0.0


def analyze_transactions(request: FraudAnalysisRequest) -> FraudAnalysisResponse:
    history = request.transaction_history
    current = request.current_transaction
    if not history:
        return empty_history_response()

    amounts = [transaction.amount for transaction in history]
    average_amount = mean(amounts)
    successful_transactions = sum(transaction.status.upper() == "SUCCESS" for transaction in history)
    failed_transactions = sum(transaction.status.upper() == "FAILED" for transaction in history)
    transaction_count = len(history)
    failed_transaction_ratio = failed_transactions / transaction_count * 100
    amount_deviation_percentage = amount_deviation(current.amount, average_amount)

    amount_behavior_risk = calculate_amount_behavior_risk(amount_deviation_percentage)
    failure_behavior_risk = calculate_failure_behavior_risk(failed_transaction_ratio)
    _, frequency_behavior_risk = calculate_frequency_behavior_risk(history)
    _, location_behavior_risk = calculate_location_behavior_risk(current, history)
    behavioral_risk = calculate_behavioral_risk(
        amount_behavior_risk, failure_behavior_risk, frequency_behavior_risk, location_behavior_risk
    )

    return FraudAnalysisResponse(
        average_amount=round(average_amount, 2),
        maximum_amount=round(max(amounts), 2),
        minimum_amount=round(min(amounts), 2),
        transaction_count=transaction_count,
        successful_transactions=successful_transactions,
        failed_transactions=failed_transactions,
        failed_transaction_ratio=round(failed_transaction_ratio, 2),
        amount_deviation_percentage=round(amount_deviation_percentage, 2),
        amount_behavior_risk=round(amount_behavior_risk, 2),
        failure_behavior_risk=round(failure_behavior_risk, 2),
        frequency_behavior_risk=round(frequency_behavior_risk, 2),
        location_behavior_risk=round(location_behavior_risk, 2),
        behavioral_risk=round(behavioral_risk, 2),
        behavior_category=get_behavior_category(behavioral_risk),
    )
