# Web release

Build from a checkout of the full ftw-app repository. The web client reads
the same protocol/ directory as the native apps. The static site, stats and
research keep their existing Worker names, bindings and domains.

1. From webApp/ run npm ci with Node 24, then npm run verify. Compare the
   contract and theme to the paired Core revision as in .github/workflows/web.yml.
2. Connect a preview build to srcfl/ftw-app. Set the working directory to
   webApp/ and watch webApp/** and protocol/**. Run npm run build. Keep the
   commit SHA available to Vite. Verify /sw.js, /p, both association files,
   the public demo and the source link to this revision.
3. Switch the production build only after preview verification. Deploy the
   static site from webApp/ using npx wrangler deploy. Keep stats and research
   separate with their own wrangler.jsonc files. Disable the previous automatic
   build before enabling the new one so two repositories cannot publish.
4. To roll back, restore the previous Worker version and build connection.
   Keep the original repository readable for older releases.
