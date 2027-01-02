import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

// What a person does to a payment when nobody is watching. Every test ends by asking the server, not the page,
// where the money is.

interface Person {
  email: string;
  password: string;
  token: string;
}

/** A new account with this much demo money. Each test makes its own, so tests can run together and again. */
async function person(request: APIRequestContext, name: string, rupees?: string): Promise<Person> {
  const login = { email: `${name}-${crypto.randomUUID()}@example.com`, password: crypto.randomUUID() };
  expect((await request.post('/api/v1/auth/register', { data: login })).status()).toBe(201);
  const { accessToken: token } = await (await request.post('/api/v1/auth/login', { data: login })).json();
  if (rupees) {
    const headers = { Authorization: `Bearer ${token}`, 'Idempotency-Key': crypto.randomUUID() };
    const deposit = await request.post('/api/v1/wallet/deposit', { headers, data: { amount: rupees } });
    expect(deposit.ok(), 'start the app with FINCORE_DEMO_DEPOSITS_ENABLED=true').toBe(true);
  }
  return { ...login, token };
}

async function balance(request: APIRequestContext, { token }: Person): Promise<string> {
  return (await (await request.get('/api/v1/wallet', { headers: { Authorization: `Bearer ${token}` } })).json()).balance;
}

async function signIn(page: Page, { email, password }: Person) {
  await page.goto('/');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password').fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

/** Opens the payment sheet and fills it in, up to but not including Confirm. */
async function preparePayment(page: Page, to: Person, rupees: string) {
  await page.getByRole('button', { name: 'Send money' }).click();
  await page.getByLabel('To', { exact: true }).fill(to.email);
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByLabel('Amount in rupees').fill(rupees);
}

const confirm = (page: Page) => page.getByRole('button', { name: 'Confirm' });

test('pressing Confirm again and again pays once', async ({ page, request }) => {
  const asha = await person(request, 'asha', '1000.00');
  const ravi = await person(request, 'ravi');
  await signIn(page, asha);
  await preparePayment(page, ravi, '500');

  await confirm(page).dblclick();
  await confirm(page).press('Enter'); // the sheet moves after the first click, so a second click alone can miss the button

  await expect(page.getByRole('status').getByText(/^Sent to/)).toBeVisible();
  await expect(page.getByRole('link', { name: '₹500.00. Add money' })).toBeVisible();
  expect(await balance(request, asha)).toBe('500.00');
  expect(await balance(request, ravi)).toBe('500.00');
});

test('paying again after the reply got lost pays once', async ({ page, request }) => {
  const asha = await person(request, 'asha', '1000.00');
  const ravi = await person(request, 'ravi');
  await signIn(page, asha);
  await preparePayment(page, ravi, '500');

  // The payment reaches the server, and the connection drops before the answer comes back.
  await page.route('**/api/v1/transfers', async (route) => {
    await route.fetch();
    await route.abort('connectionreset');
  }, { times: 1 });
  await confirm(page).click();
  await expect(page.getByRole('alert')).toContainText('Could not reach the server');
  expect(await balance(request, ravi), 'the first try did arrive').toBe('500.00');

  await confirm(page).click();

  await expect(page.getByText('it went through only once')).toBeVisible();
  expect(await balance(request, asha)).toBe('500.00');
  expect(await balance(request, ravi)).toBe('500.00');
});

test('paying more than the balance is refused and moves nothing', async ({ page, request }) => {
  const asha = await person(request, 'asha', '1000.00');
  const ravi = await person(request, 'ravi');
  await signIn(page, asha);
  await preparePayment(page, ravi, '1000.01');

  await confirm(page).click();

  await expect(page.getByRole('alert')).toContainText('The wallet balance is lower than the requested amount.');
  await expect(confirm(page), 'the form is back, not the "Sent" screen').toBeEnabled();
  await expect(page.getByLabel('Amount in rupees')).toHaveValue('1,000.01');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: /Refused/ })).toBeVisible();
  expect(await balance(request, asha)).toBe('1000.00');
  expect(await balance(request, ravi)).toBe('0.00');
});

test('nonsense is stopped before it reaches the server', async ({ page, request }) => {
  const asha = await person(request, 'asha', '1000.00');
  const ravi = await person(request, 'ravi');
  let payments = 0;
  page.on('request', (sent) => {
    if (sent.url().endsWith('/api/v1/transfers')) payments++;
  });
  await signIn(page, asha);
  await page.getByRole('button', { name: 'Send money' }).click();

  const to = page.getByLabel('To', { exact: true });
  for (const [typed, answer] of [
    ['ravi', 'Enter the email address of a FinCore account.'],
    [asha.email, 'You cannot send money to yourself.'],
  ] as const) {
    await to.fill(typed);
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.getByText(answer)).toBeVisible();
  }

  await to.fill(ravi.email);
  await page.getByRole('button', { name: 'Continue' }).click();
  for (const [typed, answer] of [
    ['five hundred', 'Enter an amount.'],
    ['0', 'The smallest amount is 0.01.'],
  ] as const) {
    await page.getByLabel('Amount in rupees').fill(typed);
    await confirm(page).click();
    await expect(page.getByText(answer)).toBeVisible();
  }

  expect(payments).toBe(0);
  expect(await balance(request, asha)).toBe('1000.00');
});
