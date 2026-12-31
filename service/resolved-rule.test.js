const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");

let rule;
const polkit = { Result: { YES: true }, addRule: fn => { rule = fn; } };
vm.runInNewContext(fs.readFileSync(__dirname + "/49-xrayt-resolved.rules", "utf8"), { polkit });
const service = { system_unit: "xrayt.service", no_new_privileges: true };
function authorized(action, link, subject) {
    return rule({
        id: "org.freedesktop.resolve1." + action,
        lookup: key => key === "interface" ? link : undefined
    }, subject);
}
for (const action of ["set-dns-servers", "set-domains", "set-default-route", "revert"]) {
    assert.equal(authorized(action, "xrayt0", service), true);
    assert.equal(authorized(action, "eth0", service), undefined);
    assert.equal(authorized(action, undefined, service), undefined);
    assert.equal(authorized(action, "xrayt0", { ...service, system_unit: "other.service" }), undefined);
    assert.equal(authorized(action, "xrayt0", { ...service, no_new_privileges: false }), undefined);
}
assert.equal(authorized("set-dnssec", "xrayt0", service), undefined);
