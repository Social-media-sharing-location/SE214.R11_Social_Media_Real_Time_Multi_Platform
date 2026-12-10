import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const secureMediaSource = readFileSync(
  join(here, "..", "src", "components", "secure-media.tsx"),
  "utf8",
);

test("secure-media never retains a persistent blobCache across mounts (P1 revocation safety)", () => {
  assert.doesNotMatch(
    secureMediaSource,
    /\bblobCache\b/,
    "secure-media must not keep a persistent blobCache that could serve revoked private media or retain unbounded video Blobs",
  );
  assert.match(
    secureMediaSource,
    /inflightBlobs/,
    "secure-media should deduplicate only currently in-flight fetches",
  );
  assert.match(
    secureMediaSource,
    /controller\.abort\(\)/,
    "secure-media must abort in-flight fetches on unmount and session epoch change",
  );
  assert.match(
    secureMediaSource,
    /clearInflightMedia\(api\.getVersion\(\)\)/,
    "secure-media must clear and abort in-flight fetches whenever session epoch changes",
  );
});
