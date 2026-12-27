{
  description = "Bird for Android (ARM64 and x86_64)";
  nixConfig = {
    extra-substituters = [ "https://signal.cachix.org" ];
    extra-trusted-public-keys = [ "signal.cachix.org-1:paB0aO+HyCvbEyfCHIgwy7qWuQ6ZEiEhtzfYqQCTCJw=" ];
  };
  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  outputs = { self, nixpkgs }:
    let
      system = "x86_64-linux";
      pkgs = import nixpkgs {
        inherit system;
        config = { allowUnfree = true; android_sdk.accept_license = true; };
      };
      sdk = (pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ "37.0" ];
        buildToolsVersions = [ "36.0.0" ];
        includeNDK = true;
        ndkVersions = [ "28.0.13004108" ];
        includeEmulator = false;
      }).androidsdk;
      pin = pkgs.lib.splitString "\n" (builtins.readFile ./upstream.lock);
      tag = builtins.head pin;
      source = pkgs.fetchgit {
        url = "https://github.com/signalapp/Signal-Android.git";
        inherit tag;
        leaveDotGit = true;
        fetchSubmodules = false;
        # Git packfiles can differ across fetches. Keep only the original
        # commit object alongside the checkout in the fixed-output hash.
        postFetch = ''
          git -C "$out" cat-file commit HEAD > "$out/.upstream-commit"
          rm -rf "$out/.git"
        '';
        hash = builtins.elemAt pin 3;
      };
      distribution = pkgs.fetchurl {
        url = "https://services.gradle.org/distributions/gradle-9.6.0-all.zip";
        sha256 = "87a2216cc1f9122192d4e0fe905ffdf1b4c72cff797e9f733b174e157cadd396";
      };
      gradleZip = pkgs.linkFarm "gradle-dist" { "gradle-9.6.0-all.zip" = distribution; };
      scripts = builtins.path {
        path = ./scripts;
        name = "scripts";
        filter = path: type: builtins.elem (baseNameOf path) [ "build.sh" "prepare.sh" ];
      };
      build = attrs: pkgs.runCommand attrs.name ({
        nativeBuildInputs = with pkgs; [ git jdk21_headless python3 ];
        JAVA_HOME = pkgs.jdk21_headless;
        GIT_PAGER = "cat";
        ANDROID_HOME = "${sdk}/libexec/android-sdk";
        SSL_CERT_FILE = "${pkgs.cacert}/etc/ssl/certs/ca-bundle.crt";
      } // attrs) ''
        export HOME="$TMPDIR/home" GRADLE_USER_HOME="$TMPDIR/gradle"
        mkdir -p "$HOME" "$GRADLE_USER_HOME"
        cp -r ${scripts} scripts
        cp -r ${./patches} patches
        cp ${./upstream.lock} upstream.lock
        cp -r ${source} work
        chmod -R u+w work
        # Recreate a shallow checkout for Gradle and the patch checks.
        mv work/.upstream-commit upstream.commit
        git -C work init -q --object-format=sha1
        git -C work add -f .
        rev=$(git -C work hash-object -w -t commit ../upstream.commit)
        echo "$rev" > work/.git/shallow
        test "$(git -C work write-tree)" = "$(git -C work rev-parse "$rev^{tree}")"
        git -C work update-ref HEAD "$rev"
        git -C work tag "${tag}"
        bash scripts/prepare.sh --existing
        cp -r ${./tests} tests
        python3 -B -m unittest discover -s tests
        substituteInPlace work/gradle/wrapper/gradle-wrapper.properties \
          --replace-fail 'distributionUrl=https\://services.gradle.org/distributions/gradle-9.6.0-all.zip' 'distributionUrl=file://${gradleZip}/gradle-9.6.0-all.zip'
        echo "android.aapt2FromMavenOverride=$ANDROID_HOME/build-tools/36.0.0/aapt2" >> work/gradle.properties
        ${attrs.setup}
        ${attrs.command or "bash scripts/build.sh"}
        ${attrs.install}
      '';
      deps = build {
        name = "signal-maven-${tag}";
        outputHashMode = "recursive";
        outputHash = builtins.elemAt pin 4;
        setup = ''
          # Prefer the Google-hosted Central mirror on shared CI runners.
          # Keep the upstream repositories as fallbacks and verify the full output.
          for file in work/{,build-logic/}{settings,build}.gradle.kts work/wire-handler/lib/build.gradle.kts; do
            substituteInPlace "$file" --replace-fail 'mavenCentral()' \
              'maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
              mavenCentral()'
          done
          echo 'org.gradle.logging.level=info' >> "$GRADLE_USER_HOME/gradle.properties"
        '';
        install = ''
          mkdir -p "$out"
          cd "$GRADLE_USER_HOME/caches/modules-2/files-2.1"
          for file in */*/*/*/*; do
            IFS=/ read -r group artifact version hash filename <<< "$file"
            install -Dm644 "$file" "$out/''${group//.//}/$artifact/$version/$filename"
          done
        '';
      };
      aiControllerProject = {
        name = "Signal";
        newChat = "worktree";
        serverType = "cx43";
        fallbackServerTypes = [ "cx23" ];
        repositories = {
          signal = {
            url = "https://github.com/fkz/Signal.git";
            branch = "main";
          };
        };
        vm.configuration = { pkgs, ... }:
          let
            signalGitCredential = pkgs.writeScriptBin "signal-git-credential" (
              "#!${pkgs.python3}/bin/python3\n" + builtins.readFile ./scripts/signal-git-credential.py
            );
          in {
            environment.systemPackages = with pkgs; [
              jq
              openssl
              signalGitCredential
            ];
            programs.git = {
              enable = true;
              config = {
                credential.interactive = "never";
                credential."https://github.com".useHttpPath = true;
                credential."https://github.com/fkz/Signal.git".helper = [ "" "${signalGitCredential}/bin/signal-git-credential" ];
                credential."https://github.com/fkz/Signal".helper = [ "" "${signalGitCredential}/bin/signal-git-credential" ];
              };
            };
            systemd.tmpfiles.rules = [
              "d /run/signal-github-auth 0700 runner users -"
            ];
            nix.settings = {
              experimental-features = [ "nix-command" "flakes" ];
              extra-substituters = [ "https://signal.cachix.org" ];
              extra-trusted-public-keys = [ "signal.cachix.org-1:paB0aO+HyCvbEyfCHIgwy7qWuQ6ZEiEhtzfYqQCTCJw=" ];
            };
          };
      };
      aiControllerModule = { lib, pkgs, ... }: {
        services.ai-controller = {
          projects.signal = lib.mkMerge [
            (lib.mkDefault aiControllerProject)
            { scripts.signal-github-token.autoApprove = lib.mkDefault false; }
          ];
          scripts.check-signal-update = {
            description = "Prüft auf eine neue stabile Signal-Android-Version und startet bei Bedarf einen Update-Chat";
            target = "controller";
            timeout = 120;
            memoryMax = "256M";
            cpuQuota = "100%";
            tasksMax = 32;
            content = "#!${pkgs.python3}/bin/python3\n" + builtins.readFile ./scripts/check-signal-update.py;
          };
          scripts.signal-github-token = {
            description = "Erzeugt ein kurzlebiges GitHub-App-Token (1h, nur fkz/Signal) für git push auf dem Worker";
            target = "worker";
            secrets = [ "signal-app-id" "signal-app-key" ];
            timeout = 60;
            memoryMax = "256M";
            cpuQuota = "100%";
            tasksMax = 32;
            content = builtins.readFile ./scripts/signal-github-token.py;
          };
          cronJobs.signal-update = {
            description = "Täglich prüfen, ob eine neue stabile Signal-Version bereitsteht";
            schedule = lib.mkDefault "0 8 * * *";
            timezone = lib.mkDefault "Europe/Berlin";
            script = "check-signal-update";
            project = lib.mkDefault "signal";
          };
        };
      };
    in {
      lib.aiControllerProject = aiControllerProject;
      nixosModules = {
        aiController = aiControllerModule;
        default = aiControllerModule;
      };
      packages.${system} = let
        release = abi: build {
          name = "bird-${abi}-${tag}-${builtins.elemAt pin 2}";
          command = "BIRD_ABI=${abi} bash scripts/build.sh";
          setup = ''
            export MAVEN_REPO="$TMPDIR/maven"
            cp -rs ${deps} "$MAVEN_REPO"
            chmod -R u+w "$MAVEN_REPO"
            python3 ${./scripts/maven-aliases.py} "$MAVEN_REPO"
            cp ${./offline.gradle} "$GRADLE_USER_HOME/init.gradle"
          '';
          install = "mv out $out";
        };
      in {
        default = release "arm64-v8a";
        x86_64 = release "x86_64";
        inherit deps source;
        dev = build {
          name = "signal-dev-${tag}";
          setup = "";
          command = ''
            mkdir -p "$out"
            mv work "$out/work"
            cp -rs ${deps} "$out/maven"
            chmod -R u+w "$out/maven"
            python3 ${./scripts/maven-aliases.py} "$out/maven"
            ln -s "$JAVA_HOME" "$out/jdk"
            ln -s "$ANDROID_HOME" "$out/sdk"
            cp ${./offline.gradle} "$out/offline.gradle"
          '';
          install = "";
        };
      };
    };
}
