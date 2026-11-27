export const formatPrice = (price: number, currency: string) => {
  const normalizedCurrency = currency?.trim() || "VND";
  try {
    return new Intl.NumberFormat("vi-VN", {
      style: "currency",
      currency: normalizedCurrency,
    }).format(price);
  } catch {
    return new Intl.NumberFormat("vi-VN", {
      style: "currency",
      currency: "VND",
    }).format(price);
  }
};
