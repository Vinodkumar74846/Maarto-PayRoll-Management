// Use the local calendar so midnight near a month boundary doesn't shift to UTC.
export function currentMonth() {
  const today = new Date();
  return today.getFullYear() + "-" + String(today.getMonth() + 1).padStart(2, "0");
}
