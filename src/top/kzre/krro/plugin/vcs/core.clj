(ns top.kzre.krro.plugin.vcs.core
  "VCS 插件入口。利用交互系统收集命令参数，提供友好的选择列表。"
  (:require [top.kzre.krro.core.project :as proj]
            [top.kzre.krro.core.command :as cmd]
            [top.kzre.krro.core.plugin :as plugin]
            [top.kzre.krro.core.message :as msg]
            [top.kzre.krro.plugin.vcs.internal.protocol :as proto]
            [top.kzre.krro.plugin.vcs.internal.core :as core]
            [top.kzre.krro.plugin.vcs.internal.resolvers :as resolvers]))


(defn- restore-state [project vcs]
  (let [head-snap (get-in vcs [:snapshots (:head-snapshot-id vcs)])
        protected (select-keys project @proj/protected-keys)]
    (merge (:data head-snap) protected {:krro/vcs vcs})))

;; ── 命令处理函数（纯数据转换）────────────────────────
(defn- commit [project message]
  (let [vcs (or (:krro/vcs project)
                (core/make-vctree (proj/user-data project)))]
    (assoc project :krro/vcs (proto/commit! vcs message))))

(defn- checkout [project ref]
  (if-let [vcs (:krro/vcs project)]
    (let [new-vcs (proto/checkout! vcs ref)]
      (if (= new-vcs vcs) project (restore-state project new-vcs)))
    project))

(defn- create-branch [project name]
  (if-let [vcs (:krro/vcs project)]
    (assoc project :krro/vcs (proto/create-branch! vcs name))
    project))

(defn- create-tag [project name]
  (if-let [vcs (:krro/vcs project)]
    (assoc project :krro/vcs (proto/create-tag! vcs name))
    project))

(defn- merge-branch [project branch-name]
  (if-let [vcs (:krro/vcs project)]
    (let [result (proto/merge-branch! vcs branch-name)]
      (if (= :ok (:status result))
        (restore-state project (:tree result))
        project))
    project))

(defn- diff [project id-a id-b]
  (if-let [vcs (:krro/vcs project)]
    (let [snap-a (get-in vcs [:snapshots id-a])
          snap-b (get-in vcs [:snapshots id-b])
          d (proto/diff vcs snap-a snap-b)]
      (msg/message (str "Diff: " d)))
    (msg/error "No VCS repository."))
  project)

(defn- log-entries [project]
  (if-let [vcs (:krro/vcs project)]
    (let [entries (proto/log vcs)]
      (msg/message (str "VCS Log (" (count entries) " commits):"))
      (doseq [s entries]
        (msg/message (str (:id s) " - " (get-in s [:meta :message])))))
    (msg/error "No VCS repository."))
  project)

(defn- current-branch-name [project]
  (if-let [vcs (:krro/vcs project)]
    (msg/message (str "Current branch: " (proto/current-branch vcs)))
    (msg/error "No VCS repository."))
  project)

;; ── 选项生成函数（用于 :choice 交互）─────────────────
(defn- branch-options []
  (when-let [vcs (:krro/vcs @proj/project)]
    (let [branches (proto/branches vcs)]
      (keys branches))))

(defn- tag-options []
  (when-let [vcs (:krro/vcs @proj/project)]
    (keys (:tags vcs))))

(defn- commit-options []
  (when-let [vcs (:krro/vcs @proj/project)]
    (mapv (fn [s] (str (:id s) " - " (get-in s [:meta :message])))
          (proto/log vcs))))

;; ── 定义 :vcs-resolver 插件类型的行为（顶层）───────
(plugin/define-plugin :krro.plugin/vcs-resolver [resolver]
                      (resolvers/register-resolver! resolver)
                      (proj/update-project!
                        (fn [proj-data]
                          (if-let [vcs (:krro/vcs proj-data)]
                            (assoc proj-data :krro/vcs
                                             (assoc vcs :asset-resolvers
                                                        (vec (cons (core/->DefaultAssetResolver) @resolvers/resolver-registry))))
                            proj-data))))

;; ── 插件初始化 ──────────────────────────────────────
(defn init []
  (proj/register-protected-key! :krro/vcs)
  (proj/update-project!
    (fn [p]
      (if (:krro/vcs p)
        p
        (assoc p :krro/vcs (core/make-vctree (proj/user-data p))))))

  ;; 注册命令，优化交互体验
  (cmd/register-command! :krro.command/vcs-commit commit
                         :description "Commit current state"
                         :interactive [[:string "Commit message: "]])

  (cmd/register-command! :krro.command/vcs-checkout checkout
                         :description "Checkout a branch or commit"
                         ;; 提供分支名和标签选择，同时允许手动输入提交ID
                         :interactive [[:choice branch-options "Branch or tag: "]])

  (cmd/register-command! :krro.command/vcs-branch create-branch
                         :description "Create a new branch"
                         :interactive [[:string "New branch name: "]])

  (cmd/register-command! :krro.command/vcs-tag create-tag
                         :description "Create a tag"
                         :interactive [[:string "Tag name: "]])

  (cmd/register-command! :krro.command/vcs-merge merge-branch
                         :description "Merge a branch"
                         :interactive [[:choice branch-options "Merge branch: "]])

  (cmd/register-command! :krro.command/vcs-diff diff
                         :description "Show diff between two commits"
                         ;; 两次选择，从提交历史中挑选
                         :interactive [[:choice commit-options "First commit: "]
                                       [:choice commit-options "Second commit: "]])

  ;; 无交互参数，直接执行
  (cmd/register-command! :krro.command/vcs-log log-entries
                         :description "Show commit history")
  (cmd/register-command! :krro.command/vcs-current-branch current-branch-name
                         :description "Show current branch name"))

;; ── 注册插件（加载时自动执行）─────────────────────────
(plugin/register-plugin! {:name :krro.plugin/vcs :init init})