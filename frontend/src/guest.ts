// A guest account (decision 0061): a made-up address and a random password, so nobody has to give a real one to look around.

/** Addresses under .example never belong to anyone. docker/mysql/reset.sql creates these three. */
const DOMAIN = '@demo.example';
const DEMO_PEOPLE = ['asha', 'kabir', 'meera'].map((name) => name + DOMAIN);

export function guestAccount(): { email: string; password: string } {
  return { email: `guest-${crypto.randomUUID().slice(0, 13)}${DOMAIN}`, password: crypto.randomUUID() };
}

/** Who the payment sheet offers: the people already paid, and for a guest also the ready-made ones. */
export function peopleToPay(recent: string[], self: string): string[] {
  return self.endsWith(DOMAIN) ? [...new Set([...recent, ...DEMO_PEOPLE])] : recent;
}
