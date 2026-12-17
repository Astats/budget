export async function load(): Promise<unknown> {
  const response = await fetch('/api/v1/transactions');
  return response.json();
}
