"""Common names (English + Arabic) -> standard symbols. Lower-case keys."""

ALIASES = {
    "gold": "XAUUSD", "xau": "XAUUSD", "ذهب": "XAUUSD", "الذهب": "XAUUSD", "دهب": "XAUUSD",
    "silver": "XAGUSD", "فضة": "XAGUSD", "الفضة": "XAGUSD",
    "euro": "EURUSD", "يورو": "EURUSD", "اليورو": "EURUSD",
    "pound": "GBPUSD", "cable": "GBPUSD", "باوند": "GBPUSD", "الباوند": "GBPUSD", "استرليني": "GBPUSD",
    "yen": "USDJPY", "ين": "USDJPY", "الين": "USDJPY",
    "bitcoin": "BTCUSD", "btc": "BTCUSD", "btcusdt": "BTCUSD", "بيتكوين": "BTCUSD", "البيتكوين": "BTCUSD",
    "ethereum": "ETHUSD", "eth": "ETHUSD", "ethusdt": "ETHUSD", "ايثيريوم": "ETHUSD", "إيثيريوم": "ETHUSD",
    "sp500": "US500", "s&p500": "US500", "s&p 500": "US500", "spx": "US500",
    "nasdaq": "US100", "nas100": "US100", "ناسداك": "US100",
    "apple": "AAPL", "ابل": "AAPL", "آبل": "AAPL",
    "oil": "USOIL", "wti": "USOIL", "نفط": "USOIL", "النفط": "USOIL",
}


def canonical(symbol: str) -> str:
    s = (symbol or "").strip()
    return ALIASES.get(s.lower(), s.upper().replace("/", "").replace(" ", ""))
