// Loopback fixture only. Use the Java demo helper's shape outside finsim/v1.
import { Bank } from "../src/bank.js";
import { buildApp } from "../src/server.js";

const bank = new Bank();
const app = buildApp(bank);
app.get("/sample/accounts", async () => ({
  "ACC-1": bank.balanceOf("ACC-1")!.toFixed(),
  "ACC-2": bank.balanceOf("ACC-2")!.toFixed(),
}));
await app.listen({ host: "127.0.0.1", port: Number(process.argv[2]) });
