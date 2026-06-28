(ns top.kzre.krro.plugin.vcs.internal.core
  "版本控制核心实现，包括资产解析、快照、分支及 VCTree。"
  (:require
   [top.kzre.krro.core.project :as proj]
   [top.kzre.krro.plugin.vcs.internal.protocol :as proto]
   [top.kzre.krro.plugin.vcs.internal.resolvers :as resolvers])
  (:import
   [java.time Instant]
   [java.util UUID]))

;; ── 纯数据记录 ───────────────────────────────────────
(defrecord Snapshot [id data meta])          ;; id, 项目数据, 元信息
(defrecord BranchRef [name head-id])         ;; 分支名, 指向的快照ID

;; ── 默认资产解析器：整个项目视为一个资产 ──────────────
(defrecord DefaultAssetResolver []
  proto/IAssetResolver
  (resolve-assets [_ project-data]
    {[] project-data})
  (assemble-project [_ asset-map]
    (get asset-map [])))


;; ── VCTree 实现 ─────────────────────────────────────
(defrecord VCTree [snapshots branches tags current-branch-id head-snapshot-id ]
  proto/IVCTree
  (commit! [this message]
    (let [user-data   (proj/user-data)   ;; 直接调用内核工具
          new-snap    (->Snapshot (str (UUID/randomUUID))
                                  user-data
                                  {:message message :timestamp (str (Instant/now))})
          new-snaps   (assoc snapshots (:id new-snap) new-snap)
          new-branches (update branches current-branch-id assoc :head-id (:id new-snap))]
      (->VCTree new-snaps new-branches tags current-branch-id (:id new-snap))))

  (checkout! [this ref]
    (let [target-id (or (get-in branches [ref :head-id]) ref)
          new-branch-id (if (contains? branches ref) ref current-branch-id)]  ;; 如果是分支名，更新当前分支
      (if (contains? snapshots target-id)
        (assoc this :head-snapshot-id target-id :current-branch-id new-branch-id)
        (throw (ex-info "Invalid ref" {:ref ref})))))

  (create-branch! [this name]
    (if (contains? branches name)
      (throw (ex-info "Branch already exists" {:name name}))
      (assoc this :branches (assoc branches name (->BranchRef name head-snapshot-id)))))

  (merge-branch! [this branch-name]
    (if-let [target-branch (get branches branch-name)]
      (let [target-snap    (get snapshots (:head-id target-branch))
            current-snap   (get snapshots head-snapshot-id)
            combined       (resolvers/resolver)
            assets-current (proto/resolve-assets combined (:data current-snap))
            assets-target  (proto/resolve-assets combined (:data target-snap))
            conflicts
            (reduce-kv
              (fn [acc path target-data]
                (let [current-data (get assets-current path ::none)]
                  (if (or (= current-data ::none) (= current-data target-data))
                    acc   ;; 无冲突：新增或相同
                    (conj acc {:path   path
                               :ours   current-data
                               :theirs target-data}))))
              []
              assets-target)]
        (if (seq conflicts)
          {:status :conflict :tree this :conflicts conflicts}
          (let [merged-assets (merge assets-current assets-target)
                merged-data   (proto/assemble-project combined merged-assets)
                new-snap      (->Snapshot (str (UUID/randomUUID))
                                          merged-data
                                          {:message   (str "Merge branch '" branch-name "'")
                                           :timestamp (str (Instant/now))})
                new-snaps     (assoc snapshots (:id new-snap) new-snap)
                new-branches  (update branches current-branch-id assoc :head-id (:id new-snap))]
            {:status :ok
             :tree   (->VCTree new-snaps new-branches tags current-branch-id (:id new-snap) )})))
      (throw (ex-info "Branch not found" {:branch branch-name}))))

  (create-tag! [this name]
    (if (contains? tags name)
      (throw (ex-info "Tag already exists" {:name name}))
      (assoc this :tags (assoc tags name head-snapshot-id))))

  (log [_] (->> snapshots vals (sort-by :timestamp)))

  (current-branch [_] current-branch-id)
  (branches [this]
    (:branches this))
  (diff [_ snapshot-a snapshot-b]
    (let [combined (resolvers/resolver)
          assets-a (proto/resolve-assets combined (:data snapshot-a))
          assets-b (proto/resolve-assets combined (:data snapshot-b))]
      (reduce-kv
        (fn [acc path data-a]
          (let [data-b (get assets-b path)]
            (if (not= data-a data-b)
              (assoc acc path {:before data-a :after data-b})
              acc)))
        {}
        assets-a))))

;; ── 构造函数 ────────────────────────────────────────
(defn make-vctree
  "创建一个新的版本库，可选择附加自定义资产解析器。"
  [initial-data ]
  (let [root-snap (->Snapshot (str (UUID/randomUUID))
                              initial-data
                              {:message "Initial commit" :timestamp (str (Instant/now))})
        main-branch (->BranchRef "main" (:id root-snap))]
    (->VCTree {(:id root-snap) root-snap}
              {"main" main-branch}
              {}
              "main"
              (:id root-snap))))